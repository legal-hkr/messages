package sh.hnet.messages.mms

import android.app.Activity
import android.app.PendingIntent
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.mms.pdu.PduComposer
import sh.hnet.messages.mms.pdu.PduHeaders
import sh.hnet.messages.mms.pdu.PduParser
import sh.hnet.messages.mms.pdu.SendConf
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.OutgoingAttachment
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.notify.ConversationShortcuts
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Region
import sh.hnet.messages.phone.Sims

/** Where an MMS being sent stands (`message_meta`, key `mms-send:<row>`, with its tries); a sent one has none, a failed one is in the failed box. */
enum class MmsSendState {
    /** Written to the outbox by this app, not handed to the system yet (only this app's rows are ever sent by it: another app's outbox MMS are left alone). */
    QUEUED,

    /** Asked of the system's MmsService; its answer awaited. Never handed over again by itself: without an answer it fails after [MmsSender]'s wait, and a tap sends it again (the carrier may have it already). */
    SENDING,

    /** Mobile data is off (or no data network): sent when there is one (SPEC §5.8). */
    WAITING_FOR_DATA,

    /** Failed for now (the carrier unreachable): tried again by itself, a few times. */
    RETRYING,
}

/**
 * Sending MMS (LOGIKA §8): the message goes to the provider's outbox first, with its parts (its bubble shows "Sending…" at once), then from the provider as an M-Send.req through the system's MmsService for its SIM; the answer (M-Send.conf) moves it to sent, with the carrier's Message-ID, or to failed. Without mobile data, or with the carrier unreachable, it stays in the outbox and is tried again ([MmsJob]), a limited number of times. Blocking work: off the main thread.
 */
class MmsSender(private val app: MessagesApplication) {
    private val writer = MmsWriter(app)

    /** One change at a time: a send's start, its answer, the start-up reset don't cross. */
    private val lock = Mutex()

    /** When each send under way in this process was asked for: one with no answer for [STALE_MS] is tried again. */
    private val started = ConcurrentHashMap<Long, Long>()

    /** The debug build's pretend MMSC: answers a send (the system's result code and the M-Send.conf). A release build never sets it. */
    @Volatile
    var pretendServer: ((ByteArray) -> MmsDownloads.PretendAnswer)? = null

    /**
     * Sends one MMS to [addresses] of [threadId]: [text], [subject] and [attachments] (their prepared files), with [subId] or the conversation's SIM. Returns the row, or null when the provider refused it.
     */
    suspend fun send(threadId: Long, addresses: List<String>, text: String, subject: String?, attachments: List<OutgoingAttachment>, subId: Int?): Long? {
        val id: Long
        val sim: Int
        try {
            sim = Sims.real(subId ?: app.sims.subIdWithoutAsking(addresses, threadId))
            val region = Region.of(app)
            // Numbers as the carrier wants them (international); e-mail addresses as they are
            val recipients = addresses.map { address -> if (Addresses.kind(address) == AddressKind.NUMBER) PhoneNumbers.e164(address, region) ?: address else address }
            val files = attachments.map { it to OutgoingFiles.file(app, it) }
            id = writer.insertOutgoing(threadId, recipients, subject, text, files, sim, System.currentTimeMillis())
            // Taken before it is dispatched, and marked as this app's own: the job sends only rows it knows
            started[id] = 0L
            lock.withLock { put(id, MmsSendState.QUEUED, null) }
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't write an MMS to the outbox: ${e.javaClass.simpleName}")
            return null
        }
        withContext(NonCancellable) { dispatch(id, sim) }
        runCatching { ConversationShortcuts.push(app, app.store, app.people, threadId, app.preferences.display.first().avatarColors) }
        return id
    }

    /** A failed MMS sent again by hand (a tap on its bubble, the selection's or the details' Retry): back to the outbox, its tries counted anew. Claimed first, so the job meanwhile doesn't send it too. */
    /** How each try ended (the MMS's id): the state it waits in, or null when it was sent or failed. A conversation follows the tries the user started by hand, and says "Still no mobile data" for one that waits for it again, as an SMS that found no service. */
    val ends = MutableSharedFlow<Pair<Long, MmsSendState?>>(extraBufferCapacity = 32)

    /**
     * An MMS waiting for mobile data or for another try, sent now by hand (a tap on its bubble, Retry in the selection or its details – as a waiting SMS); claimed under the lock with its box checked, so the job's try isn't doubled. Its tries aren't reset: a hand's try counts as one.
     */
    suspend fun sendNow(id: Long): Boolean {
        try {
            val sim = writer.outgoingRow(id)?.subId ?: return false
            val claimed = lock.withLock {
                if (started.containsKey(id) || !writer.inOutbox(id)) return@withLock false
                val waiting = state(id).let { it == MmsSendState.WAITING_FOR_DATA || it == MmsSendState.RETRYING }
                if (waiting) started[id] = 0L
                waiting
            }
            if (claimed) withContext(NonCancellable) { dispatch(id, sim) }
            return claimed
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't send an MMS now: ${e.javaClass.simpleName}")
            started.remove(id)
            return false
        }
    }

    suspend fun retry(id: Long) {
        try {
            val sim = writer.outgoingRow(id)?.subId ?: return
            val claimed = lock.withLock {
                if (started.containsKey(id)) return@withLock false
                started[id] = 0L
                if (!writer.moveOutgoing(id, Telephony.Mms.MESSAGE_BOX_FAILED, Telephony.Mms.MESSAGE_BOX_OUTBOX)) {
                    started.remove(id)
                    return@withLock false
                }
                forget(id)
                put(id, MmsSendState.QUEUED, null)
                true
            }
            if (claimed) withContext(NonCancellable) { dispatch(id, sim) }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't send an MMS again: ${e.javaClass.simpleName}")
            started.remove(id)
        }
    }

    /**
     * Hands the outgoing MMS [id] (claimed in [started]) to the system's MmsService: its M-Send.req into a file of ours, one answer intent for this try; when it went is kept, so a new process knows an answer may still come. Any failure here fails the message (never the app).
     */
    private suspend fun dispatch(id: Long, subId: Int) {
        val now = System.currentTimeMillis()
        val file = MmsFiles.file(app, fileName(id, now))
        try {
            val bytes = writer.sendReq(id)?.let { PduComposer(it).make() }
            if (bytes == null) {
                Log.w(TAG, "An MMS couldn't be made to send")
                started.remove(id)
                lock.withLock { fail(id) }
                return
            }
            // Still to send? (sent by an earlier try's late answer, failed or deleted meanwhile: left alone)
            val handing = lock.withLock {
                if (!writer.inOutbox(id)) return@withLock false
                started[id] = now
                put(id, MmsSendState.SENDING, app.meta.get(key(id))?.code)
                app.meta.put(MessageMeta(sentAtKey(id), null, (now / 1000).toInt()))
                true
            }
            if (!handing) {
                started.remove(id)
                return
            }
            watch(id, now)
            val pretend = pretendServer
            if (pretend != null) {
                val answer = pretend(bytes)
                onSent(id, now, answer.result, answer.httpStatus, answer.pdu)
                return
            }
            file.writeBytes(bytes)
            val result = PendingIntent.getBroadcast(app, 0, MmsResultReceiver.sent(app, id, now), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT)
            smsManager(subId).sendMultimediaMessage(app, MmsFiles.uri(app, file), null, null, result)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't ask for an MMS to be sent: ${e.javaClass.simpleName}")
            started.remove(id)
            file.delete()
            runCatching { lock.withLock { fail(id) } }
        }
    }

    /**
     * A send without an answer for [STALE_MS] fails ("Not sent"; a tap sends it again): handed over, it may have reached the carrier, and sending it again by itself could deliver it twice (review). One sent or deleted meanwhile leaves its state.
     */
    private fun watch(id: Long, stamp: Long) {
        app.appScope.launch(Dispatchers.IO) {
            delay(STALE_MS)
            runCatching {
                lock.withLock {
                    if (started[id] != stamp) return@withLock
                    started.remove(id)
                    if (!writer.inOutbox(id)) {
                        forget(id)
                        return@withLock
                    }
                    Log.w(TAG, "An MMS send got no answer")
                    fail(id)
                }
            }
        }
    }

    /**
     * The system's answer to send request [stamp]: sent (the carrier's M-Send.conf says so), or what stands in the way. A success counts whenever it comes – after the 5-minute watch, in a new process – so a message the carrier took is never sent again (review); a failure counts only for the request under way.
     */
    suspend fun onSent(id: Long, stamp: Long, result: Int, httpStatus: Int, data: ByteArray?) {
        MmsFiles.file(app, fileName(id, stamp)).delete()
        lock.withLock {
            val conf = if (result == Activity.RESULT_OK) data?.let { PduParser(it, true).parseOrNull() } as? SendConf else null
            val status = conf?.responseStatus ?: PduHeaders.RESPONSE_STATUS_OK
            if (result == Activity.RESULT_OK && status == PduHeaders.RESPONSE_STATUS_OK) {
                started.remove(id)
                val messageId = conf?.messageId?.let { String(it, Charsets.ISO_8859_1) }
                // From the outbox, or from failed when the answer came after its wait (it was sent after all: no "Not sent", no Retry to send it twice)
                if (writer.moveOutgoing(id, listOf(Telephony.Mms.MESSAGE_BOX_OUTBOX, Telephony.Mms.MESSAGE_BOX_FAILED), Telephony.Mms.MESSAGE_BOX_SENT, messageId)) {
                    writer.outgoingRow(id)?.let { MessageNotifications.cancelNotSent(app, it.threadId) }
                }
                forget(id)
                ends.tryEmit(id to null)
                return
            }
            // This try's answer: the one started in this process, or – in a new process, which started nothing – the last one handed over, by its time (review: a failure after a restart waited 30 minutes for "Not sent" instead of waiting for data)
            val ours = started[id]?.let { it == stamp } ?: (app.meta.get(sentAtKey(id))?.code == (stamp / 1000).toInt())
            if (!ours || !writer.inOutbox(id)) {
                Log.i(TAG, "A late failure of an earlier MMS send (result $result)")
                return
            }
            started.remove(id)
            when {
                result == SmsManager.MMS_ERROR_DATA_DISABLED || result == SmsManager.MMS_ERROR_NO_DATA_NETWORK -> settle(id, MmsSendState.WAITING_FOR_DATA)
                result == SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS || result == SmsManager.MMS_ERROR_IO_ERROR || result == SmsManager.MMS_ERROR_RETRY || result == SmsManager.MMS_ERROR_HTTP_FAILURE -> {
                    Log.i(TAG, "An MMS send failed for now (result $result, HTTP $httpStatus)")
                    settle(id, MmsSendState.RETRYING)
                }
                result != Activity.RESULT_OK -> {
                    Log.i(TAG, "An MMS send failed (result $result)")
                    fail(id)
                }
                // The carrier's transient errors are tried again; its permanent ones end it
                status in PduHeaders.RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE until PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_FAILURE -> {
                    Log.i(TAG, "The carrier refused an MMS for now (status $status)")
                    settle(id, MmsSendState.RETRYING)
                }
                else -> {
                    Log.i(TAG, "The carrier refused an MMS (status $status)")
                    fail(id)
                }
            }
        }
    }

    /** Keeps a try's [state] (under the lock): every automatic way counts its tries, and after a few the MMS fails (a tap sends it again); those left to try schedule [MmsJob]. */
    private suspend fun settle(id: Long, state: MmsSendState) {
        val tries = (app.meta.get(key(id))?.code ?: 0) + 1
        val limit = if (state == MmsSendState.WAITING_FOR_DATA) MAX_WAITS else MAX_TRIES
        if (tries > limit) {
            fail(id)
            return
        }
        put(id, state, tries)
        ends.tryEmit(id to state)
        if (state == MmsSendState.WAITING_FOR_DATA) app.dataWatch.start()
        // A minute more with each try (at most ten while waiting for data)
        MmsJob.schedule(app, RETRY_DELAY_MS * (if (state == MmsSendState.WAITING_FOR_DATA) tries.coerceAtMost(10) else tries))
    }

    /** The MMS failed: into the failed box (its bubble says "Not sent", a tap tries again), its state gone; off screen the "Not sent" notification. */
    private suspend fun fail(id: Long) {
        forget(id)
        ends.tryEmit(id to null)
        if (!writer.moveOutgoing(id, Telephony.Mms.MESSAGE_BOX_OUTBOX, Telephony.Mms.MESSAGE_BOX_FAILED)) return
        val threadId = writer.outgoingRow(id)?.threadId ?: return
        if (!app.isVisible(threadId)) {
            val address = app.store.participants(threadId).firstOrNull() ?: return
            MessageNotifications.showNotSent(app, app.people, threadId, address)
        }
    }

    private suspend fun forget(id: Long) {
        app.meta.delete(key(id))
        app.meta.delete(sentAtKey(id))
    }

    /**
     * The job: sends again this app's MMS waiting for data or for another try, and one written but never handed over (the process ended first); a send handed over whose answer hasn't come in [STALE_MS] fails instead. Each claimed under the lock with its box checked, so a send, a Retry or a late answer meanwhile isn't doubled. Another app's outbox rows (no state of this app's) are left alone.
     */
    suspend fun retryWaiting() {
        val now = System.currentTimeMillis()
        var stopped = false
        var waitingAnswer = false
        try {
            writer.outbox().forEach { row ->
                try {
                    val claimed = lock.withLock {
                        if (started.containsKey(row.id) || !writer.inOutbox(row.id)) return@withLock false
                        val due = when (state(row.id)) {
                            MmsSendState.WAITING_FOR_DATA, MmsSendState.RETRYING -> true
                            MmsSendState.QUEUED -> now - row.date >= FRESH_MS
                            MmsSendState.SENDING -> {
                                val at = app.meta.get(sentAtKey(row.id))?.code?.toLong()?.times(1000) ?: 0L
                                if (now - at >= STALE_MS) fail(row.id) else waitingAnswer = true
                                false
                            }
                            null -> false
                        }
                        if (due) started[row.id] = 0L
                        due
                    }
                    if (claimed) dispatch(row.id, row.subId)
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't send an MMS again: ${e.javaClass.simpleName}")
                    started.remove(row.id)
                    stopped = true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the outgoing MMS: ${e.javaClass.simpleName}")
            stopped = true
        }
        when {
            stopped -> MmsJob.schedule(app, RETRY_DELAY_MS)
            // An answer from another process may still come: looked at again once it would be overdue
            waitingAnswer -> MmsJob.schedule(app, STALE_MS)
        }
    }

    /**
     * At start: states of rows gone go; an outbox MMS of no state of this app's (another app's, left there) older than [ABANDONED_MS] fails rather than going days late, as SMS's stale outbox; this app's are looked at by the job. Rows claimed in this process meanwhile (a Retry right after start) are left alone.
     */
    suspend fun start() {
        var retry = false
        lock.withLock {
            val rows = writer.outbox()
            val ids = rows.map { it.id }.toSet()
            app.meta.observeSends().first().forEach { meta ->
                val id = meta.key.substringAfterLast(':').toLongOrNull()
                if (id == null || id !in ids) app.meta.delete(meta.key)
            }
            val now = System.currentTimeMillis()
            rows.forEach { row ->
                if (started.containsKey(row.id)) return@forEach
                if (state(row.id) == null) {
                    if (now - row.date > ABANDONED_MS) writer.moveOutgoing(row.id, Telephony.Mms.MESSAGE_BOX_OUTBOX, Telephony.Mms.MESSAGE_BOX_FAILED)
                } else {
                    retry = true
                }
            }
        }
        if (retry) MmsJob.schedule(app, START_DELAY_MS)
    }

    suspend fun state(id: Long): MmsSendState? = app.meta.get(key(id))?.failure?.let { name -> MmsSendState.entries.firstOrNull { it.name == name } }

    private suspend fun put(id: Long, state: MmsSendState, tries: Int?) {
        app.meta.put(MessageMeta(key(id), state.name, tries))
    }

    private fun smsManager(subId: Int): SmsManager {
        val manager = app.getSystemService(SmsManager::class.java)
        return if (SubscriptionManager.isValidSubscriptionId(subId)) manager.createForSubscriptionId(subId) else manager
    }

    companion object {
        private const val TAG = "MmsSender"

        /** The key of an outgoing MMS's state in `message_meta`. */
        const val KEY_PREFIX = "mms-send:"

        fun key(id: Long) = "$KEY_PREFIX$id"

        /** When a send's latest try went (seconds, in its `code`), apart from its state: a new process knows whether an answer may still come. Also under the prefix, so [MessageMetaDao.observeSends]'s clean-up finds it. */
        private fun sentAtKey(id: Long) = "${KEY_PREFIX}at:$id"

        fun fileName(id: Long, stamp: Long) = "send-$id-$stamp.pdu"

        private const val MAX_TRIES = 5
        private const val MAX_WAITS = 45
        private const val RETRY_DELAY_MS = 60_000L
        private const val START_DELAY_MS = 5_000L
        /** A send handed over without an answer this long fails (MmsService's own tries can take minutes; a resend could deliver it twice). */
        private const val STALE_MS = 30 * 60_000L

        /** A queued row this young may still be on its way to its first dispatch: the job leaves it alone. */
        private const val FRESH_MS = 60_000L

        /** An outbox MMS of no try of ours older than this was left by another app: failed, not sent late. */
        private const val ABANDONED_MS = 10 * 60_000L
    }
}
