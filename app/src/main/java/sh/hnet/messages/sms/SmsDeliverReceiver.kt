package sh.hnet.messages.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Telephony
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.ui.flash.FlashActivity

/**
 * Receives SMS as the default messaging app (LOGIKA §7, D1: from stage 1a, so nothing is lost while
 * the app holds the role): writes it to the provider's inbox, then the conversation's notification
 * unless the conversation is on screen. The system has already dropped messages from blocked numbers
 * and type 0 pings. A flash (class 0) message isn't written: it waits in [FlashMessages] for its
 * window ([sh.hnet.messages.ui.flash.FlashActivity]); a "replace" message takes the place of the
 * sender's earlier one with the same protocol.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val app = context.applicationContext as MessagesApplication
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return
        val subId = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        receive(app, parts, subId, goAsync())
    }

    /** One received message's [parts], as the system delivered them (or, in the debug build, as a test hands them over). */
    fun receive(app: MessagesApplication, parts: List<SmsMessage>, subId: Int, pending: PendingResult?) {
        val first = parts.first()
        // A message without a sender's address is still kept (under an empty one): never dropped
        val address = first.displayOriginatingAddress ?: first.originatingAddress ?: ""
        val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
        app.appScope.launch(Dispatchers.IO) {
            try {
                if (first.messageClass == SmsMessage.MessageClass.CLASS_0) {
                    flash(app, Flash(address, body, subId, System.currentTimeMillis(), first.timestampMillis, first.protocolIdentifier, first.isReplyPathPresent, first.serviceCenterAddress))
                    return@launch
                }
                val threadId = try {
                    store(app, first, address, body, subId)
                } catch (e: Exception) {
                    // Never the message's content or sender in the log
                    Log.e(TAG, "Couldn't store a received SMS: ${e.javaClass.simpleName}")
                    null
                }
                // One came in: the memory had room after all
                // The notification too when the flag went with an earlier process (review)
                if (threadId != null) {
                    app.memoryFull.value = false
                    MessageNotifications.cancelMemoryFull(app)
                }
                if (threadId == null) {
                    // Not in the provider: the notification keeps the sender and the text, so the message isn't lost silently
                    MessageNotifications.showNotStored(app, address, body)
                } else if (!app.screener.screen(threadId, address, body) && !app.isVisible(threadId) && !MessageNotifications.muted(app, threadId)) {
                    // Caught by a rule (the Blocked folder): no notification
                    try {
                        val colors = app.preferences.display.first().avatarColors
                        MessageNotifications.showConversation(app, app.store, app.people, threadId, colors)
                    } catch (e: Exception) {
                        Log.e(TAG, "Couldn't notify a received SMS: ${e.javaClass.simpleName}")
                    }
                }
            } finally {
                pending?.finish()
            }
        }
    }

    private fun store(app: MessagesApplication, first: SmsMessage, address: String, body: String, subId: Int): Long? {
        val date = System.currentTimeMillis()
        if (first.isReplace) return app.store.replaceReceived(address, body, date, first.timestampMillis, subId, first.protocolIdentifier, first.isReplyPathPresent, first.serviceCenterAddress)
        return app.store.insertReceived(
            address = address,
            body = body,
            date = date,
            sent = first.timestampMillis,
            subId = subId,
            protocol = first.protocolIdentifier,
            replyPath = first.isReplyPathPresent,
            serviceCenter = first.serviceCenterAddress,
        )
    }

    /**
     * A flash message (SPEC §5.3.9): kept for its window; the notification on the "Flash messages" channel always (it goes when the message is answered, so leaving the window loses nothing). With the screen on the window opens over anything – a locked phone keeps it behind the lock screen until unlocked; with the screen off only the notification, and the window opens from it. On the lock screen the notification hides its text as the system's setting says.
     */
    private fun flash(app: MessagesApplication, flash: Flash) {
        val id = try {
            FlashMessages.add(app, flash)
        } catch (e: Exception) {
            // Can't be kept for the window: the notification carries the text, so it isn't lost silently
            Log.e(TAG, "Couldn't keep a flash message: ${e.javaClass.simpleName}")
            MessageNotifications.showNotStored(app, flash.address, flash.body)
            return
        }
        MessageNotifications.showFlash(app, app.people, id, flash)
        if (app.getSystemService(PowerManager::class.java)?.isInteractive != true) return
        try {
            // The system lets the default messaging app start it for a flash message; a start refused anyway fails quietly and the notification stays the way in
            app.startActivity(FlashActivity.intent(app))
        } catch (e: Exception) {
            Log.i(TAG, "The flash window waits for its notification: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "SmsDeliver"
    }
}
