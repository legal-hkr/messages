package sh.hnet.messages.mms

import sh.hnet.messages.data.Conversations
import android.app.Activity
import android.app.PendingIntent
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.mms.pdu.AcknowledgeInd
import sh.hnet.messages.mms.pdu.GenericPdu
import sh.hnet.messages.mms.pdu.NotificationInd
import sh.hnet.messages.mms.pdu.NotifyRespInd
import sh.hnet.messages.mms.pdu.PduComposer
import sh.hnet.messages.mms.pdu.PduHeaders
import sh.hnet.messages.mms.pdu.PduParser
import sh.hnet.messages.mms.pdu.RetrieveConf
import sh.hnet.messages.notify.ConversationShortcuts
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Region
import sh.hnet.messages.phone.Sims

/** Where a received MMS not downloaded yet stands (kept in the app's database as the row's `message_meta`, key `mms-download:<row>`, with its tries and whether the user asked for it). */
enum class MmsState {
    /** Asked of the system's MmsService; its answer awaited. */
    DOWNLOADING,

    /** Mobile data is off (or no data network): tried again when there is one (SPEC §5.8). */
    WAITING_FOR_DATA,

    /** Failed for now (the carrier unreachable, an I/O error): tried again by itself, a few times. */
    RETRYING,

    /** Failed: a Retry by hand. */
    FAILED,

    /** The carrier no longer holds it (expired, or gone). */
    EXPIRED,
}

/**
 * Receiving MMS (LOGIKA §8): a notification from the carrier (WAP push) is kept as the conversation's "Not downloaded" MMS; downloaded at once when Settings › MMS says so (and not in roaming unless allowed), else on Download (the carrier told "deferred", as AOSP Messaging); the system's MmsService fetches it into a file of ours, the app reads it, writes it to the provider in its conversation, removes the notification row and confirms to the carrier (m-notifyresp-ind after an automatic download, m-acknowledge-ind after one asked for). Without mobile data, or with the carrier unreachable, it waits and is tried again ([MmsJob]), a limited number of times; an expired one says so. Each MMS's state is kept in the app's database (`mms-download:<row>`). Blocking work: off the main thread.
 */
class MmsDownloads(private val app: MessagesApplication) {
    private val writer = MmsWriter(app)

    /** One change at a time: a notification's row, a download's start, its result, the start-up reset don't cross. */
    private val lock = Mutex()

    /** When each download under way in this process was asked for: one with no answer for [STALE_MS] is taken as failed (MmsService may drop a request without answering). */
    private val started = ConcurrentHashMap<Long, Long>()

    /** The debug build's pretend MMSC (`tools/sms-test.sh mms`): the emulator has none. A release build never sets it. */
    @Volatile
    var pretendServer: ((String) -> PretendAnswer?)? = null

    /** What the pretend MMSC answers a download: the system's result code and, for a success, the m-retrieve-conf. */
    class PretendAnswer(val result: Int, val pdu: ByteArray? = null, val httpStatus: Int = 0)

    /**
     * A WAP push for the app (`WAP_PUSH_DELIVER`), which came at [arrived]: an MMS notification is kept and maybe downloaded; other PDUs (delivery and read reports) wait for MMS sending (2b). Throws when the provider refused the notification: the caller keeps the PDU for later.
     */
    suspend fun onWapPush(pdu: ByteArray, subId: Int, arrived: Long = System.currentTimeMillis()) {
        when (val parsed = PduParser(pdu, PARSE_CONTENT_DISPOSITION).parseOrNull()) {
            is NotificationInd -> onNotification(parsed, subId, arrived)
            null -> Log.w(TAG, "An unreadable WAP push PDU")
            else -> Log.i(TAG, "A WAP push PDU of type ${parsed.messageType} not handled yet")
        }
    }

    private suspend fun onNotification(ind: NotificationInd, subId: Int, arrived: Long) {
        // A repeat (the same transaction, waiting or downloaded) does nothing: no second download, no second alert
        val row = lock.withLock { writer.insertNotification(ind, subId, arrived) } ?: return
        // Caught by a blocking rule: not downloaded by itself and nothing notified (owner, 1 Dec 2026: spam costs no data and no stranger's content comes onto the phone); Download in the Blocked folder as a manual download
        val sender = app.store.participants(row.threadId).singleOrNull()
        if (sender != null && app.screener.screen(row.threadId, sender, ind.subject?.string.orEmpty())) {
            respond(row, PduHeaders.STATUS_DEFERRED)
            return
        }
        if (shouldDownload(row.subId)) {
            download(row.id, auto = true)
        } else {
            respond(row, PduHeaders.STATUS_DEFERRED)
            notify(row.threadId, alert = true)
        }
    }

    /**
     * Downloads the MMS of notification row [id]: [auto] when the app decided it (Settings, a try again), else the user's Download or Retry, which starts the count of tries over. One the user asked for stays theirs through the tries again (the carrier then gets an m-acknowledge-ind, as AOSP).
     */
    suspend fun download(id: Long, auto: Boolean) {
        val now = System.currentTimeMillis()
        val (row, manual) = lock.withLock {
            val row = writer.pending(id) ?: return
            val meta = app.meta.get(key(id))
            if (row.expiry in 1..<now) {
                put(id, MmsState.EXPIRED, meta?.code)
                return
            }
            if (meta?.failure == MmsState.DOWNLOADING.name && started[id]?.let { now - it < STALE_MS } == true) return
            val manual = !auto || isManual(meta?.code)
            put(id, MmsState.DOWNLOADING, code(if (auto) tries(meta?.code) else 0, manual))
            started[id] = now
            row to manual
        }
        watch(id, row.threadId, now)
        // A file of this request alone: an answer of an earlier one that comes late doesn't read or remove it
        val file = MmsFiles.file(app, fileName(id, now))
        val pretend = pretendServer
        if (pretend != null) {
            val answer = pretend(row.contentLocation) ?: PretendAnswer(SmsManager.MMS_ERROR_HTTP_FAILURE, httpStatus = HTTP_NOT_FOUND)
            answer.pdu?.let { file.writeBytes(it) }
            onDownloaded(id, now, !manual, answer.result, answer.httpStatus)
            return
        }
        try {
            file.createNewFile()
            val uri = MmsFiles.uri(app, file)
            // One intent per request (its stamp in the data, which a fill-in can't change); mutable: MmsService adds the HTTP status to it (an explicit intent of the app's own)
            val result = PendingIntent.getBroadcast(app, 0, MmsResultReceiver.downloaded(app, id, now, !manual), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT)
            smsManager(row.subId).downloadMultimediaMessage(app, row.contentLocation, uri, null, result)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't ask for an MMS download: ${e.javaClass.simpleName}")
            started.remove(id)
            file.delete()
            lock.withLock { settle(id, row.threadId, MmsState.FAILED) }
        }
    }

    /** A download without an answer for [STALE_MS] is tried again as one the network cut short. */
    private fun watch(id: Long, threadId: Long, stamp: Long) {
        app.appScope.launch(Dispatchers.IO) {
            delay(STALE_MS)
            lock.withLock {
                if (started[id] != stamp || state(id) != MmsState.DOWNLOADING || writer.pending(id) == null) return@withLock
                started.remove(id)
                Log.w(TAG, "An MMS download got no answer")
                settle(id, threadId, MmsState.RETRYING)
            }
        }
    }

    /** The system's answer to download request [stamp]: the MMS written to its conversation, or what stands in the way. A failure of an earlier request than the one under way is only noted (the newer one answers for itself). */
    suspend fun onDownloaded(id: Long, stamp: Long, auto: Boolean, result: Int, httpStatus: Int) {
        val file = MmsFiles.file(app, fileName(id, stamp))
        try {
            lock.withLock {
                // A failure counts only for the request under way: one already given up (the 5-minute watch, a new process) was settled then
                if (result != Activity.RESULT_OK && started[id] != stamp) {
                    Log.i(TAG, "A late answer of an earlier MMS download (result $result)")
                    return
                }
                started.remove(id)
                val row = writer.pending(id) ?: return
                if (result != Activity.RESULT_OK) {
                    Log.i(TAG, "An MMS download failed (result $result, HTTP $httpStatus)")
                    settle(id, row.threadId, stateOf(result, httpStatus))
                    return
                }
                val conf = file.takeIf { it.exists() }?.readBytes()?.let { PduParser(it, PARSE_CONTENT_DISPOSITION).parseOrNull() } as? RetrieveConf
                if (conf == null) {
                    Log.w(TAG, "A downloaded MMS couldn't be read")
                    settle(id, row.threadId, MmsState.FAILED)
                    return
                }
                val status = conf.retrieveStatus
                if (status != 0 && status != PduHeaders.RETRIEVE_STATUS_OK) {
                    // The carrier answered but has no message for us: transient errors are tried again (counted), permanent ones end it
                    Log.i(TAG, "The carrier refused an MMS (retrieve status $status)")
                    settle(id, row.threadId, if (status < PduHeaders.RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE) MmsState.RETRYING else MmsState.EXPIRED)
                    return
                }
                // Already written (an earlier try ended before the notification row went): the same row comes back
                val sims = Sims.active(app)
                // The SIM it came to: is its own number known? (unknown, a single address in To and Cc is taken for it)
                val selfKnown = sims.firstOrNull { it.subId == row.subId }?.number != null || (!SubscriptionManager.isValidSubscriptionId(row.subId) && sims.any { it.number != null })
                // The sender as the notification row had it: its conversation's key, if a rule caught it there
                val notifiedFrom = app.store.participants(row.threadId)
                val (messageId, threadId) = writer.insertRetrieved(conf, row, sims.mapNotNull { it.number }, selfKnown, Region.of(app))
                writer.delete(id)
                app.meta.delete(key(id))
                acknowledge(row, conf, auto)
                // The notification row's own notification gives way to the message's
                // The sender's own conversation keeps its notification of other unread messages (review)
                if (row.threadId != threadId) notify(row.threadId, alert = false)
                if (row.threadId != threadId) {
                    // Moved to a group (a notification names only the sender, so a rule took it for one-to-one; review): the catch goes with it when nothing else is left there
                    if (notifiedFrom.isNotEmpty() && !app.store.hasMessages(row.threadId)) app.screener.release(Conversations.key(notifiedFrom))
                } else {
                    // Its text known now: the rules' words see it too (a notification has only the subject; review)
                    notifiedFrom.singleOrNull()?.let { from -> app.screener.screen(threadId, from, app.store.mmsText(messageId)) }
                }
                notify(threadId, alert = true)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't write a downloaded MMS: ${e.javaClass.simpleName}")
            runCatching { lock.withLock { if (writer.pending(id) != null && started[id] == null) put(id, MmsState.FAILED, app.meta.get(key(id))?.code) } }
        } finally {
            file.delete()
        }
    }

    /** A download the system refused (`SmsManager.MMS_ERROR_*`, as AOSP Messaging sorts them): no data → waits for data; the carrier or the network unreachable → tried again; 404 → the carrier no longer has it; the rest → Retry by hand. */
    private fun stateOf(result: Int, httpStatus: Int): MmsState = when (result) {
        SmsManager.MMS_ERROR_DATA_DISABLED, SmsManager.MMS_ERROR_NO_DATA_NETWORK -> MmsState.WAITING_FOR_DATA
        SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS, SmsManager.MMS_ERROR_IO_ERROR, SmsManager.MMS_ERROR_RETRY -> MmsState.RETRYING
        SmsManager.MMS_ERROR_HTTP_FAILURE -> if (httpStatus == HTTP_NOT_FOUND) MmsState.EXPIRED else MmsState.RETRYING
        else -> MmsState.FAILED
    }

    /**
     * Keeps a failed try's [state] (under the lock): every automatic way counts its tries, and after a few it waits for Retry by hand; those left to try again schedule [MmsJob]. Only the first failure alerts (the user may not know the MMS yet); later ones update the conversation's notification quietly.
     */
    private suspend fun settle(id: Long, threadId: Long, state: MmsState) {
        val code = app.meta.get(key(id))?.code
        val tries = tries(code) + 1
        val limit = if (state == MmsState.WAITING_FOR_DATA) MAX_WAITS else MAX_TRIES
        val settled = if ((state == MmsState.RETRYING || state == MmsState.WAITING_FOR_DATA) && tries > limit) MmsState.FAILED else state
        put(id, settled, code(tries, isManual(code)))
        // A minute more with each try (at most ten while waiting for data: it may come back any time)
        when (settled) {
            MmsState.RETRYING -> MmsJob.schedule(app, RETRY_DELAY_MS * tries)
            MmsState.WAITING_FOR_DATA -> {
                MmsJob.schedule(app, RETRY_DELAY_MS * tries.coerceAtMost(10))
                app.dataWatch.start()
            }
            else -> Unit
        }
        // Said once, at the first automatic failure (review: it came back with every try for hours, also after the user swiped it away); the bubble shows the state
        if (tries == 1 && !isManual(code)) notify(threadId, alert = true)
    }

    /** Tries again every MMS waiting for data or for another try, and any download left without an answer (the job). */
    suspend fun retryWaiting() {
        val now = System.currentTimeMillis()
        var stopped = false
        try {
            writer.pendingAll().forEach { row ->
                try {
                    // One in the Blocked folder waits for the user's Download (review: a caught conversation's earlier MMS went on downloading)
                    if (state(row.id) in setOf(MmsState.WAITING_FOR_DATA, MmsState.RETRYING, MmsState.DOWNLOADING) && app.screener.isCaught(row.threadId)) return@forEach
                    // Not abroad when the setting says so, unless the user asked for it (review: one started at home went on downloading in roaming)
                    val asked = isManual(app.meta.get(key(row.id))?.code)
                    if (!asked && !shouldDownload(row.subId)) return@forEach
                    when (state(row.id)) {
                        MmsState.WAITING_FOR_DATA, MmsState.RETRYING -> download(row.id, auto = true)
                        MmsState.DOWNLOADING -> if (started[row.id]?.let { now - it >= STALE_MS } != false) download(row.id, auto = true)
                        else -> Unit
                    }
                } catch (e: Exception) {
                    // One that couldn't be tried (the provider, the database) doesn't stop the others, and waits for the next run
                    Log.w(TAG, "Couldn't try an MMS again: ${e.javaClass.simpleName}")
                    stopped = true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the waiting MMS: ${e.javaClass.simpleName}")
            stopped = true
        }
        if (stopped) MmsJob.schedule(app, RETRY_DELAY_MS)
    }

    /**
     * At start: notifications kept as files in stages 1a–1b (LOGIKA D1) or when the provider refused one become notification rows (downloaded as Settings say); a download under way when the process ended is tried again; states of rows gone go; old exchange files go.
     */
    suspend fun start() {
        MmsFiles.tidy(app)
        PendingMmsFiles.takeAll(app) { pdu, subId, arrived -> onWapPush(pdu, subId, arrived) }
        MessageNotifications.cancelMmsWaiting(app)
        var retry = false
        lock.withLock {
            val rows = writer.pendingAll().map { it.id }.toSet()
            app.meta.observeMms().first().forEach { meta ->
                val id = meta.key.removePrefix(KEY_PREFIX).toLongOrNull()
                if (id == null || id !in rows) app.meta.delete(meta.key)
            }
            rows.forEach { id ->
                when (state(id)) {
                    // Not one of this process's: its answer won't come here
                    MmsState.DOWNLOADING -> if (!started.containsKey(id)) {
                        put(id, MmsState.RETRYING, app.meta.get(key(id))?.code)
                        retry = true
                    }
                    MmsState.RETRYING, MmsState.WAITING_FOR_DATA -> retry = true
                    else -> Unit
                }
            }
        }
        if (retry) MmsJob.schedule(app, RETRY_DELAY_MS)
    }

    suspend fun state(id: Long): MmsState? = app.meta.get(key(id))?.failure?.let { name -> MmsState.entries.firstOrNull { it.name == name } }

    private suspend fun put(id: Long, state: MmsState, tries: Int?) {
        app.meta.put(MessageMeta(key(id), state.name, tries))
    }

    /** Settings › MMS: automatic download, and in roaming only when allowed. */
    private suspend fun shouldDownload(subId: Int): Boolean {
        val settings = app.preferences.mms.first()
        if (!settings.autoDownload) return false
        if (settings.inRoaming) return true
        val telephony = app.getSystemService(TelephonyManager::class.java) ?: return true
        val roaming = try {
            (if (SubscriptionManager.isValidSubscriptionId(subId)) telephony.createForSubscriptionId(subId) else telephony).isNetworkRoaming
        } catch (_: RuntimeException) {
            false
        }
        return !roaming
    }

    /** Tells the carrier the MMS was retrieved (LOGIKA §8): m-notifyresp-ind after an automatic download, m-acknowledge-ind (with Retrieve.conf's transaction) after one asked for. */
    private fun acknowledge(row: PendingRow, conf: RetrieveConf, auto: Boolean) {
        if (auto) {
            respond(row, PduHeaders.STATUS_RETRIEVED)
        } else {
            val transaction = conf.transactionId ?: row.transactionId.toByteArray(Charsets.ISO_8859_1)
            send(row, AcknowledgeInd(version(row), transaction))
        }
    }

    /** An m-notifyresp-ind with [status]: retrieved, or deferred when it waits for Download. */
    private fun respond(row: PendingRow, status: Int) {
        send(row, NotifyRespInd(version(row), row.transactionId.toByteArray(Charsets.ISO_8859_1), status))
    }

    private fun version(row: PendingRow) = row.version.takeIf { it > 0 } ?: PduHeaders.CURRENT_MMS_VERSION

    /** Sends [pdu] to the carrier through the system's MmsService, from a file of ours; nothing waits for its answer (the carrier may repeat the notification, recognised by its transaction). */
    private fun send(row: PendingRow, pdu: GenericPdu) {
        if (pretendServer != null) return
        try {
            val bytes = PduComposer(pdu).make() ?: return
            val file = MmsFiles.file(app, "response-${row.id}-${System.nanoTime()}.pdu").apply { writeBytes(bytes) }
            smsManager(row.subId).sendMultimediaMessage(app, MmsFiles.uri(app, file), null, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't answer the carrier about an MMS: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun notify(threadId: Long, alert: Boolean) {
        if (app.isVisible(threadId) || MessageNotifications.muted(app, threadId)) return
        try {
            val colors = app.preferences.display.first().avatarColors
            MessageNotifications.showConversation(app, app.store, app.people, threadId, colors, alert = alert)
            ConversationShortcuts.push(app, app.store, app.people, threadId, colors)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't notify an MMS: ${e.javaClass.simpleName}")
        }
    }

    private fun smsManager(subId: Int): SmsManager {
        val manager = app.getSystemService(SmsManager::class.java)
        return if (SubscriptionManager.isValidSubscriptionId(subId)) manager.createForSubscriptionId(subId) else manager
    }

    companion object {
        private const val TAG = "MmsDownloads"

        /** The key of a notification row's state in `message_meta` (apart from messages' own keys, "mms:<row>"). */
        const val KEY_PREFIX = "mms-download:"

        fun key(id: Long) = "$KEY_PREFIX$id"

        /** The exchange file of download request [stamp] of row [id]. */
        fun fileName(id: Long, stamp: Long) = "download-$id-$stamp.pdu"

        /** The meta row's code: the automatic tries, and a flag for a download the user asked for. */
        private const val MANUAL = 0x10000

        private fun code(tries: Int, manual: Boolean) = tries or if (manual) MANUAL else 0

        private fun tries(code: Int?) = (code ?: 0) and (MANUAL - 1)

        private fun isManual(code: Int?) = (code ?: 0) and MANUAL != 0

        /** Orange gives Content-Disposition (`:diag`); AOSP reads it where the carrier's configuration says so. */
        private const val PARSE_CONTENT_DISPOSITION = true

        private const val HTTP_NOT_FOUND = 404

        /** Automatic tries after a transient failure before it waits for Retry; each waits a minute longer. */
        private const val MAX_TRIES = 5
        private const val RETRY_DELAY_MS = 60_000L

        /** Tries that found no mobile data (about seven hours in all) before it waits for Retry. */
        private const val MAX_WAITS = 45

        /** A download without an answer this long is taken as cut short. */
        private const val STALE_MS = 5 * 60_000L
    }
}
