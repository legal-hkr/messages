package sh.hnet.messages.sms

import android.content.Context
import androidx.core.content.edit
import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.telephony.CarrierConfigManager
import android.telephony.SmsManager
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.data.Sending
import sh.hnet.messages.model.SendFailure
import sh.hnet.messages.model.SendOutcome
import sh.hnet.messages.model.SmsCounting
import sh.hnet.messages.model.SmsLength
import sh.hnet.messages.notify.ConversationShortcuts
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Sims

/**
 * Sending SMS (LOGIKA §6): the message goes to the provider's outbox first (its bubble shows "Sending…" at once), then to the radio through `SmsManager` for its SIM, one sent intent per part; [SmsStatusReceiver] moves it to sent, failed or waiting for service as the results come, and records the delivery reports. Blocking: off the main thread.
 */
class SmsSender(private val app: MessagesApplication) {

    /**
     * Sends [text] to [address]: without its Polish letters when Settings › Sending says so (never to an emergency number); with [subId], else the conversation's SIM as [SimPicker] tells it without asking (a reply from a notification, to a declined call). The thread is asked of the provider right before the message is written (a conversation whose messages were all deleted lost its thread meanwhile). Returns the thread it went into, or null when the provider refused to keep it.
     */
    suspend fun send(address: String, text: String, subId: Int? = null, written: (Long) -> Unit = {}): Long? {
        val settings = app.preferences.sending.first()
        val body = SmsCounting.outgoing(text, settings.withoutPolish, isEmergency(address))
        val threadId: Long
        val id: Long
        val sim: Int
        val reports: Boolean
        try {
            threadId = app.store.threadFor(setOf(address))
            // The debug build's pretend SIM sends through the real one, and the message is the real one's
            // The conversation's addresses as the thread keeps them (the screen remembers its SIM under those), not as this message wrote them
            sim = Sims.real(subId ?: app.sims.subIdWithoutAsking(app.store.participants(threadId).ifEmpty { listOf(address) }, threadId, isEmergency(address)))
            reports = settings.deliveryReports && carrierReports(sim)
            id = app.store.insertOutgoing(threadId, address, body, sim, reports)?.lastPathSegment?.toLongOrNull() ?: return null
            written(id)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't write a message to the outbox: ${e.javaClass.simpleName}")
            return null
        }
        withContext(NonCancellable) { dispatch(id, threadId, address, body, sim, reports, nextAttempt()) }
        // A conversation with traffic is one the system knows (its shortcut, SPEC §5.12)
        ConversationShortcuts.push(app, app.store, app.people, threadId, app.preferences.display.first().avatarColors)
        return threadId
    }

    /**
     * Sends a failed or waiting message again, as it is (SPEC §5.3.4: Retry). Taken from failed or waiting in one step, so a second tap or the waiting messages' job meanwhile sends it once; a new try's number, so the earlier try's late answers are ignored.
     */
    suspend fun retry(id: Long) {
        val row = app.store.smsRow(id) ?: return
        val reports = app.preferences.sending.first().deliveryReports && carrierReports(row.subId)
        if (!app.store.claimForResend(id, reports)) return
        withContext(NonCancellable) {
            // The earlier reason goes before the try, so a refusal of this one keeps its own (review)
            app.meta.delete("sms:$id")
            dispatch(id, row.threadId, row.address, row.body, row.subId, reports, nextAttempt())
        }
    }

    /**
     * Hands the message to the radio, its parts with their sent (and delivery) intents, after noting the try and its parts. A refusal before any part went marks it failed at once, with its reason and the "Not sent" notification as any failure.
     */
    private suspend fun dispatch(id: Long, threadId: Long, address: String, body: String, subId: Int, reports: Boolean, attempt: Int) {
        try {
            val manager = smsManager(subId)
            val parts = manager.divideMessage(body).ifEmpty { arrayListOf(body) }
            app.sending.put(Sending(id, attempt, parts.size))
            val sent = ArrayList<PendingIntent>(parts.size)
            val delivered = if (reports) ArrayList<PendingIntent>(parts.size) else null
            parts.indices.forEach { part ->
                sent.add(statusIntent(SmsStatusReceiver.ACTION_SENT, id, attempt, part))
                delivered?.add(statusIntent(SmsStatusReceiver.ACTION_DELIVERED, id, attempt, part))
            }
            manager.sendMultipartTextMessage(address, null, parts, sent, delivered)
        } catch (e: Exception) {
            Log.e(TAG, "The radio refused a message: ${e.javaClass.simpleName}")
            if (app.store.moveFromOutbox(id, Telephony.TextBasedSmsColumns.MESSAGE_TYPE_FAILED)) {
                app.store.setSmsStatus(id, Telephony.TextBasedSmsColumns.STATUS_NONE)
                app.meta.put(MessageMeta("sms:$id", SendFailure.OTHER.name, null))
                app.sendResults.tryEmit(id to SendOutcome.Failed(SendFailure.OTHER, 0))
                if (!app.isVisible(threadId)) MessageNotifications.showNotSent(app, app.people, threadId, address)
            }
        }
    }

    /**
     * A part's result intent to [SmsStatusReceiver]: mutable, as the system adds the result's extras ("errorCode", the delivery report's PDU); explicit, and told apart by the message, the try and the part.
     */
    /**
     * A try's number, unique across messages and restarts (review: the provider may give a deleted message's row id to the next one, and a try counted per message from 1 let the old one's late report land on the new one).
     */
    private fun nextAttempt(): Int = synchronized(attempts) {
        val next = (attempts.getInt(LAST_ATTEMPT, 0) + 1).let { if (it <= 0) 1 else it }
        attempts.edit(commit = true) { putInt(LAST_ATTEMPT, next) }
        next
    }

    private val attempts by lazy { app.getSharedPreferences("sending", Context.MODE_PRIVATE) }

    private fun statusIntent(action: String, id: Long, attempt: Int, part: Int): PendingIntent {
        val intent = Intent(action, "sms-status://$id/$attempt/$part".toUri(), app, SmsStatusReceiver::class.java)
            .putExtra(SmsStatusReceiver.EXTRA_ID, id)
            .putExtra(SmsStatusReceiver.EXTRA_ATTEMPT, attempt)
        return PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun smsManager(subId: Int): SmsManager {
        val manager = app.getSystemService(SmsManager::class.java)
        return if (SubscriptionManager.isValidSubscriptionId(subId)) manager.createForSubscriptionId(subId) else manager
    }

    /** Whether the carrier gives SMS delivery reports (the owner's Orange does, `:diag`); true when it can't be read. */
    private fun carrierReports(subId: Int): Boolean = if (app.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) true else try {
        app.getSystemService(CarrierConfigManager::class.java)?.getConfigForSubId(subId, CarrierConfigManager.KEY_MMS_SMS_DELIVERY_REPORT_ENABLED_BOOL)?.getBoolean(CarrierConfigManager.KEY_MMS_SMS_DELIVERY_REPORT_ENABLED_BOOL, true) ?: true
    } catch (_: SecurityException) {
        true
    } catch (_: IllegalArgumentException) {
        true
    }

    /** Whether [address] is an emergency number (never transliterated, never asked a SIM for: SPEC §5.18, SPEC-sim-and-composer §5). */
    fun isEmergency(address: String): Boolean = try {
        app.getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(address) == true
    } catch (_: Exception) {
        // A device without telephony, or the check refused: treated as one, so nothing is changed in the text
        true
    }

    companion object {
        private const val LAST_ATTEMPT = "last_attempt"
        private const val TAG = "SmsSender"

        /** How the platform counts [text] into parts (SPEC §4.3); the composer's counter and the details' type. */
        fun length(text: String): SmsLength {
            val counted = SmsMessage.calculateLength(text, false)
            return SmsLength(parts = counted[0], units = counted[1], remaining = counted[2], unicode = counted[3] == SmsMessage.ENCODING_16BIT)
        }
    }
}
