package sh.hnet.messages.provider

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.util.Log
import androidx.core.net.toUri
import java.nio.charset.Charset
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import sh.hnet.messages.model.Attachment
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.Box
import sh.hnet.messages.model.Conversation
import sh.hnet.messages.model.Delivery
import sh.hnet.messages.model.MediaPage
import sh.hnet.messages.model.Message
import sh.hnet.messages.model.PendingMms
import sh.hnet.messages.model.Transport

/**
 * The system's Telephony provider, the only store of messages (LOGIKA §3.1): no other part of the app
 * knows its addresses or columns. Every call reads or writes at once, so it belongs off the main thread.
 */
class MessageStore(private val context: Context) {
    private val resolver = context.contentResolver

    /** A change anywhere in the messages (sent, received, read, deleted, by this app or another). */
    val changes: Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        // The SMS and MMS providers notify their own addresses and the joint one; all three, as a write may tell only one
        for (uri in listOf(MMS_SMS, Telephony.Sms.CONTENT_URI, Telephony.Mms.CONTENT_URI)) resolver.registerContentObserver(uri, true, observer)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }

    /**
     * Every conversation with at least one message, newest first: the threads with their participants,
     * each with its newest message (the provider's joint query, LOGIKA §3.1) and its unread count.
     */
    fun conversations(): List<Conversation> {
        val participants = participants()
        val unread = unreadCounts()
        val latest = ArrayList<Message>()
        resolver.query(Telephony.Threads.CONTENT_URI, LATEST_COLUMNS, null, null, "normalized_date DESC")?.use { cursor ->
            val row = Row(cursor)
            while (cursor.moveToNext()) row.message(threadIdColumn = true)?.let(latest::add)
        }
        val messages = withMmsContent(latest, group = { participants[it]?.let { addresses -> addresses.size > 1 } ?: false })
        return messages.mapNotNull { message ->
            val addresses = participants[message.threadId] ?: return@mapNotNull null
            Conversation(message.threadId, addresses, message, unread[message.threadId] ?: 0)
        }
    }

    /** A thread's participants by thread, from the threads' recipient ids and the canonical addresses. */
    private fun participants(): Map<Long, List<String>> {
        val addresses = HashMap<Long, String>()
        resolver.query(CANONICAL_ADDRESSES, arrayOf("_id", "address"), null, null, null)?.use { c ->
            while (c.moveToNext()) addresses[c.getLong(0)] = c.getString(1).orEmpty()
        }
        val threads = HashMap<Long, List<String>>()
        resolver.query(SIMPLE_THREADS, arrayOf("_id", Telephony.Threads.RECIPIENT_IDS), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val ids = c.getString(1).orEmpty().split(' ').mapNotNull { it.toLongOrNull() }
                threads[c.getLong(0)] = ids.mapNotNull { addresses[it] }.filter { it.isNotBlank() }
            }
        }
        return threads
    }

    /** One thread's participants: its row of the threads, then only its recipients' canonical addresses (not the whole tables, read on every change and every received SMS). */
    fun participants(threadId: Long): List<String> {
        val ids = resolver.query(SIMPLE_THREADS, arrayOf(Telephony.Threads.RECIPIENT_IDS), "_id = ?", arrayOf(threadId.toString()), null)?.use { c ->
            if (c.moveToFirst()) c.getString(0).orEmpty().split(' ').mapNotNull { it.toLongOrNull() } else null
        }.orEmpty()
        if (ids.isEmpty()) return emptyList()
        val addresses = HashMap<Long, String>()
        resolver.query(CANONICAL_ADDRESSES, arrayOf("_id", "address"), "_id IN (${ids.joinToString(",")})", null, null)?.use { c ->
            while (c.moveToNext()) addresses[c.getLong(0)] = c.getString(1).orEmpty()
        }
        return ids.mapNotNull { addresses[it] }.filter { it.isNotBlank() }
    }

    private fun unreadCounts(): Map<Long, Int> {
        val counts = HashMap<Long, Int>()
        fun count(uri: Uri, selection: String) = resolver.query(uri, arrayOf("thread_id"), selection, null, null)?.use { c ->
            while (c.moveToNext()) counts.merge(c.getLong(0), 1, Int::plus)
        }
        count(Telephony.Sms.CONTENT_URI, "read = 0 AND type = ${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_INBOX}")
        count(Telephony.Mms.CONTENT_URI, "read = 0 AND msg_box = ${Telephony.BaseMmsColumns.MESSAGE_BOX_INBOX} AND m_type IN ($M_NOTIFICATION_IND, $M_RETRIEVE_CONF)")
        return counts
    }

    /**
     * The newest [limit] messages of [threadId] in time order (oldest first), and whether older ones
     * exist. The conversation asks for more as it scrolls up (LOGIKA §3.1).
     */
    fun messages(threadId: Long, limit: Int, group: Boolean): Page {
        // A limit may be every message (Select all): no room asked for up front
        val newestFirst = ArrayList<Message>(minOf(limit, PAGE_ROOM))
        var more = false
        resolver.query(threadUri(threadId), MESSAGE_COLUMNS, null, null, "normalized_date DESC")?.use { cursor ->
            val row = Row(cursor, threadId)
            while (cursor.moveToNext()) {
                if (newestFirst.size == limit) {
                    more = true
                    break
                }
                row.message(threadIdColumn = false)?.let(newestFirst::add)
            }
        }
        return Page(withMmsContent(newestFirst) { group }.asReversed(), more)
    }

    data class Page(val messages: List<Message>, val more: Boolean)

    /**
     * Every picture and video of [threadId]'s MMS, oldest first and in each message's part order (the viewer's pages, SPEC §5.7): the whole conversation, not only the pages the screen has read. Drafts and MMS not downloaded have none.
     */
    fun media(threadId: Long, group: Boolean, senders: MutableMap<Long, String?> = HashMap()): List<MediaPage> {
        class Row(val id: Long, val date: Long, val own: Boolean)
        val rows = HashMap<Long, Row>()
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box"), "thread_id = ? AND m_type != $M_NOTIFICATION_IND AND msg_box != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}", arrayOf(threadId.toString()), null)?.use { c ->
            while (c.moveToNext()) rows[c.getLong(0)] = Row(c.getLong(0), c.getLong(1) * 1000, c.getInt(2) != Telephony.Mms.MESSAGE_BOX_INBOX)
        }
        if (rows.isEmpty()) return emptyList()
        val pages = ArrayList<Pair<MediaPage, Int>>()
        rows.keys.chunked(MAX_IN).forEach { ids ->
            resolver.query(MMS_PARTS, arrayOf("_id", "mid", "ct", "seq", "name", "fn", "cl"), "mid IN (${ids.joinToString(",")})", null, null)?.use { c ->
                while (c.moveToNext()) {
                    val type = c.getString(2).orEmpty()
                    val kind = AttachmentKind.of(type)
                    if (kind != AttachmentKind.PHOTO && kind != AttachmentKind.VIDEO) continue
                    val row = rows[c.getLong(1)] ?: continue
                    pages += MediaPage(c.getLong(0), row.id, "mms:${row.id}", row.date, row.own, null, type, kind == AttachmentKind.VIDEO, c.getString(4) ?: c.getString(5) ?: c.getString(6)) to c.getInt(3)
                }
            }
        }
        // Senders only in a group, and only for messages that have media; a message's sender never changes, so [senders] keeps them across reads (one query per message otherwise, at every change)
        if (group) pages.map { it.first }.filter { !it.own }.map { it.messageId }.distinct().forEach { id -> if (id !in senders) senders[id] = mmsSender(id) }
        return pages.sortedWith(compareBy<Pair<MediaPage, Int>>({ it.first.date }, { it.first.messageId }, { it.second }, { it.first.partId }))
            .map { (page, _) -> if (page.own) page else page.copy(sender = senders[page.messageId]) }
    }

    /**
     * [threadId]'s files (SPEC §5.6 Media and files): its MMS parts that aren't a picture, a video or the text – files, voice notes, contact cards –, newest first, a message's in their order. From the MMS and part tables alone (review: reading every message for them was slow in a long conversation).
     */
    fun files(threadId: Long): List<FilePart> {
        val dates = HashMap<Long, Long>()
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "date"), "thread_id = ? AND m_type != $M_NOTIFICATION_IND AND msg_box != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}", arrayOf(threadId.toString()), null)?.use { c ->
            while (c.moveToNext()) dates[c.getLong(0)] = c.getLong(1) * 1000
        }
        if (dates.isEmpty()) return emptyList()
        val files = ArrayList<Pair<FilePart, Int>>()
        dates.keys.chunked(MAX_IN).forEach { ids ->
            resolver.query(MMS_PARTS, arrayOf("_id", "mid", "ct", "seq", "name", "fn", "cl"), "mid IN (${ids.joinToString(",")})", null, null)?.use { c ->
                while (c.moveToNext()) {
                    val type = c.getString(2).orEmpty()
                    val kind = AttachmentKind.of(type) ?: continue
                    if (kind == AttachmentKind.PHOTO || kind == AttachmentKind.VIDEO || type.equals("text/plain", ignoreCase = true)) continue
                    val mid = c.getLong(1)
                    val date = dates[mid] ?: continue
                    files += FilePart(Attachment(c.getLong(0), type, kind, c.getString(4) ?: c.getString(5) ?: c.getString(6)), "mms:$mid", date) to c.getInt(3)
                }
            }
        }
        return files.sortedWith(compareByDescending<Pair<FilePart, Int>> { it.first.date }.thenBy { it.first.messageKey }.thenBy { it.second }).map { it.first }
    }

    /**
     * [messages] with their MMS's text, attachments and (in groups) senders filled in: parts in one
     * query for all of them, the sender from each received MMS's addresses.
     */
    private fun withMmsContent(messages: List<Message>, group: (Long) -> Boolean): List<Message> {
        if (messages.none { it.transport == Transport.MMS }) return messages
        val mms = messages.filter { it.transport == Transport.MMS && it.pending == null }
        val texts = HashMap<Long, StringBuilder>()
        val attachments = HashMap<Long, MutableList<Attachment>>()
        mms.map { it.id }.chunked(MAX_IN).forEach { ids ->
            resolver.query(MMS_PARTS, arrayOf("_id", "mid", "ct", "text", "name", "fn", "cl"), "mid IN (${ids.joinToString(",")})", null, "seq ASC, _id ASC")?.use { c ->
                while (c.moveToNext()) {
                    val mid = c.getLong(1)
                    val type = c.getString(2).orEmpty()
                    if (type.equals("text/plain", ignoreCase = true)) {
                        c.getString(3)?.takeIf { it.isNotBlank() }?.let { text -> texts.getOrPut(mid) { StringBuilder() }.apply { if (isNotEmpty()) append('\n') }.append(text) }
                    } else {
                        val kind = AttachmentKind.of(type) ?: continue
                        val name = c.getString(4) ?: c.getString(5) ?: c.getString(6)
                        attachments.getOrPut(mid) { ArrayList() }.add(Attachment(c.getLong(0), type, kind, name))
                    }
                }
            }
        }
        return messages.map { message ->
            if (message.transport != Transport.MMS) return@map message
            val sender = if (!message.own && group(message.threadId)) mmsSender(message.id) else message.sender
            message.copy(text = texts[message.id]?.toString().orEmpty(), attachments = attachments[message.id].orEmpty(), sender = sender)
        }
    }

    /** A received MMS's sender ("From", PDU address type 137). */
    private fun mmsSender(id: Long): String? =
        resolver.query("content://mms/$id/addr".toUri(), arrayOf("address"), "type = $ADDRESS_FROM", null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    /** Marks a conversation's received messages read and seen (it is on screen, SPEC §5.3.2). */
    /** Marks [threadId]'s messages read; with [upTo], only those that came by then (a message arriving meanwhile stays unread). */
    fun markRead(threadId: Long, upTo: Long? = null) {
        val values = ContentValues().apply {
            put("read", 1)
            put("seen", 1)
        }
        val until = upTo?.let { " AND date <= $it" }.orEmpty()
        // The MMS table keeps seconds
        val untilMms = upTo?.let { " AND date <= ${it / 1000}" }.orEmpty()
        resolver.update(Telephony.Sms.CONTENT_URI, values, "thread_id = ? AND (read = 0 OR seen = 0)$until", arrayOf(threadId.toString()))
        resolver.update(Telephony.Mms.CONTENT_URI, values, "thread_id = ? AND (read = 0 OR seen = 0)$untilMms", arrayOf(threadId.toString()))
    }

    /**
     * Writes a received SMS to the inbox (LOGIKA §7) and returns its thread (null: not stored); the provider files it
     * under the sender's thread itself. [date] is when it arrived, [sent] when the network says it went.
     */
    fun insertReceived(address: String, body: String, date: Long, sent: Long, subId: Int, protocol: Int, replyPath: Boolean, serviceCenter: String?, read: Boolean = false): Long? {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.DATE_SENT, sent)
            put(Telephony.Sms.READ, if (read) 1 else 0)
            put(Telephony.Sms.SEEN, if (read) 1 else 0)
            put(Telephony.Sms.SUBSCRIPTION_ID, subId)
            put(Telephony.Sms.PROTOCOL, protocol)
            put(Telephony.Sms.REPLY_PATH_PRESENT, if (replyPath) 1 else 0)
            serviceCenter?.let { put(Telephony.Sms.SERVICE_CENTER, it) }
        }
        val uri = resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) ?: return null
        // Stored: its thread, or -1 when it can't be read back (stored all the same, so no "not saved" notification)
        return resolver.query(uri, arrayOf(Telephony.Sms.THREAD_ID), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: -1L
    }

    /**
     * A "replace" message (TP-PID 0x41–0x47, a voicemail count or a balance, LOGIKA §7): takes the place of the newest received one from the same sender with the same protocol, as AOSP Messaging does – its text and times, unread again; none such: a new one. Returns its thread (null: not stored).
     */
    @Synchronized
    fun replaceReceived(address: String, body: String, date: Long, sent: Long, subId: Int, protocol: Int, replyPath: Boolean, serviceCenter: String?): Long? {
        // No sender to match: a new one, never someone else's
        if (address.isBlank()) return insertReceived(address, body, date, sent, subId, protocol, replyPath, serviceCenter)
        // The same SIM's only (two SIMs: each line's voicemail count is its own)
        val sim = if (subId >= 0) " AND ${Telephony.Sms.SUBSCRIPTION_ID} = $subId" else ""
        val old = resolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID),
            "${Telephony.Sms.ADDRESS} = ? AND ${Telephony.Sms.PROTOCOL} = ?$sim",
            arrayOf(address, protocol.toString()),
            "${Telephony.Sms.DATE} DESC",
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null }
            ?: return insertReceived(address, body, date, sent, subId, protocol, replyPath, serviceCenter)
        val values = ContentValues().apply {
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.DATE_SENT, sent)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            put(Telephony.Sms.SUBSCRIPTION_ID, subId)
            put(Telephony.Sms.REPLY_PATH_PRESENT, if (replyPath) 1 else 0)
            serviceCenter?.let { put(Telephony.Sms.SERVICE_CENTER, it) }
        }
        return if (resolver.update(smsUri(old.first), values, null, null) == 1) old.second else insertReceived(address, body, date, sent, subId, protocol, replyPath, serviceCenter)
    }

    /**
     * Writes an SMS being sent to the outbox (LOGIKA §6, step 1) and returns its row; null when the provider refused it. [deliveryPending] marks it as waiting for its delivery report.
     */
    fun insertOutgoing(threadId: Long, address: String, body: String, subId: Int, deliveryPending: Boolean): Uri? {
        val values = ContentValues().apply {
            put(Telephony.Sms.THREAD_ID, threadId)
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.TYPE, Telephony.TextBasedSmsColumns.MESSAGE_TYPE_OUTBOX)
            put(Telephony.Sms.STATUS, if (deliveryPending) Telephony.TextBasedSmsColumns.STATUS_PENDING else Telephony.TextBasedSmsColumns.STATUS_NONE)
            put(Telephony.Sms.SUBSCRIPTION_ID, subId)
        }
        return resolver.insert(Telephony.Sms.CONTENT_URI, values)
    }

    /**
     * An SMS's place (sent, failed, queued) and, for a failure, the carrier's code – only while it is still in the outbox, so an answer that comes late (or twice) can't move a message somewhere else. Returns whether it moved.
     */
    fun moveFromOutbox(id: Long, type: Int, errorCode: Int? = null): Boolean {
        val values = ContentValues().apply {
            put(Telephony.Sms.TYPE, type)
            errorCode?.let { put(Telephony.Sms.ERROR_CODE, it) }
        }
        return resolver.update(smsUri(id), values, "${Telephony.Sms.TYPE} = ${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_OUTBOX}", null) == 1
    }

    /**
     * An SMS taken for sending again: back to the outbox, keeping its place in the conversation (its `date`; the owner, 30 Nov 2026: several waiting messages tapped kept swapping places), the time of this try in `date_sent` – only from failed or waiting, in one step, so two taps (or a tap and the waiting messages' job) send it once. Returns whether this caller took it.
     */
    fun claimForResend(id: Long, deliveryPending: Boolean): Boolean {
        val values = ContentValues().apply {
            put(Telephony.Sms.TYPE, Telephony.TextBasedSmsColumns.MESSAGE_TYPE_OUTBOX)
            put(Telephony.Sms.DATE_SENT, System.currentTimeMillis())
            put(Telephony.Sms.ERROR_CODE, 0)
            put(Telephony.Sms.STATUS, if (deliveryPending) Telephony.TextBasedSmsColumns.STATUS_PENDING else Telephony.TextBasedSmsColumns.STATUS_NONE)
        }
        val from = "${Telephony.Sms.TYPE} IN (${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_FAILED}, ${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_QUEUED})"
        return resolver.update(smsUri(id), values, from, null) == 1
    }

    /**
     * Messages left in the outbox for longer than [olderThanMs] (the radio's answer never came: the phone restarted, the process died between the provider and the radio) become failed, so they can be sent again. Returns their ids.
     */
    fun failStaleOutbox(olderThanMs: Long): List<Long> {
        // The last try counts: a message sent again keeps its first date and has the try's time in date_sent
        val where = "${Telephony.Sms.TYPE} = ${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_OUTBOX} AND max(${Telephony.Sms.DATE}, ifnull(${Telephony.Sms.DATE_SENT}, 0)) < ?"
        val args = arrayOf((System.currentTimeMillis() - olderThanMs).toString())
        val ids = resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), where, args, null)?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }.orEmpty()
        return ids.filter { moveFromOutbox(it, Telephony.TextBasedSmsColumns.MESSAGE_TYPE_FAILED) }
    }

    fun setSmsStatus(id: Long, status: Int) {
        resolver.update(smsUri(id), ContentValues().apply { put(Telephony.Sms.STATUS, status) }, null, null)
    }

    /** An SMS as sending needs it again: its thread, address, text, SIM, place and delivery status. */
    data class SmsRow(val id: Long, val threadId: Long, val address: String, val body: String, val subId: Int, val type: Int, val status: Int)

    fun smsRow(id: Long): SmsRow? = resolver.query(
        smsUri(id),
        arrayOf(Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.SUBSCRIPTION_ID, Telephony.Sms.TYPE, Telephony.Sms.STATUS),
        null,
        null,
        null,
    )?.use { c -> if (c.moveToFirst()) SmsRow(id, c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getInt(3), c.getInt(4), c.getInt(5)) else null }

    /** Every SMS waiting for service (`QUEUED`), oldest first. */
    fun queued(): List<Long> = resolver.query(
        Telephony.Sms.CONTENT_URI,
        arrayOf("_id"),
        "${Telephony.Sms.TYPE} = ${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_QUEUED}",
        null,
        "${Telephony.Sms.DATE} ASC",
    )?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }.orEmpty()

    /** The SIM a conversation's newest received message came on; null when none is known. */
    fun lastReceivedSubId(threadId: Long): Int? = resolver.query(
        Telephony.Sms.CONTENT_URI,
        arrayOf(Telephony.Sms.SUBSCRIPTION_ID),
        "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.TYPE} = ${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_INBOX}",
        arrayOf(threadId.toString()),
        "${Telephony.Sms.DATE} DESC",
    )?.use { c -> if (c.moveToFirst()) c.getInt(0).takeIf { it >= 0 } else null }

    /** Deletes messages by their keys ("sms:12", "mms:7"); the provider removes a thread left without messages itself. */
    fun delete(keys: Collection<String>) {
        val sms = keys.filter { it.startsWith("sms:") }.mapNotNull { it.removePrefix("sms:").toLongOrNull() }
        val mms = keys.filter { it.startsWith("mms:") }.mapNotNull { it.removePrefix("mms:").toLongOrNull() }
        sms.chunked(MAX_IN).forEach { ids -> resolver.delete(Telephony.Sms.CONTENT_URI, "_id IN (${ids.joinToString(",")})", null) }
        mms.chunked(MAX_IN).forEach { ids -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id IN (${ids.joinToString(",")})", null) }
    }

    /** Deletes whole conversations (SPEC §5.10): each thread's messages up to [upTo] (one that came later stays, and keeps its conversation); the provider drops a thread with its last message. */
    fun deleteThreads(threadIds: Collection<Long>, upTo: Newest) {
        threadIds.forEach { id ->
            resolver.delete(Telephony.Sms.CONTENT_URI, "thread_id = ? AND _id <= ?", arrayOf(id.toString(), upTo.sms.toString()))
            resolver.delete(Telephony.Mms.CONTENT_URI, "thread_id = ? AND _id <= ?", arrayOf(id.toString(), upTo.mms.toString()))
        }
    }

    /**
     * The newest SMS and MMS rows when a delete was asked for: what a whole conversation's delete takes, so a message arriving during its Undo stays. By row, not by date (owner's test: messages dated later than the delete – the demo set's, an MMS with its sender's clock ahead – stayed, and kept the conversation).
     */
    data class Newest(val sms: Long, val mms: Long)

    fun newest(): Newest {
        fun top(uri: Uri): Long = resolver.query(uri, arrayOf("_id"), null, null, "_id DESC")?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L
        return Newest(top(Telephony.Sms.CONTENT_URI), top(Telephony.Mms.CONTENT_URI))
    }

    /** Whether the user has written to [threadId] (a sent, outbox, failed or queued SMS, or a sent or outbox MMS): the blocking rules leave it alone (SPEC §5.11). Drafts don't count. */
    fun written(threadId: Long): Boolean {
        val sms = resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND type IN (${Telephony.Sms.MESSAGE_TYPE_SENT}, ${Telephony.Sms.MESSAGE_TYPE_OUTBOX}, ${Telephony.Sms.MESSAGE_TYPE_FAILED}, ${Telephony.Sms.MESSAGE_TYPE_QUEUED})", arrayOf(threadId.toString()), null)?.use { it.count > 0 } == true
        if (sms) return true
        return resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND msg_box IN (${Telephony.Mms.MESSAGE_BOX_SENT}, ${Telephony.Mms.MESSAGE_BOX_OUTBOX})", arrayOf(threadId.toString()), null)?.use { it.count > 0 } == true
    }

    /**
     * The Blocked folder's 30 days (SPEC §5.11): deletes [threadId]'s received messages from [from] (when it was caught – what came before stays, review) to [before], none locked; returns the deleted ones' keys ("sms:12", "mms:7", for the app's own rows about them) and whether any message is left.
     */
    fun deleteCaught(threadId: Long, from: Long, before: Long): Pair<List<String>, Boolean> {
        val keys = ArrayList<String>()
        val sms = "thread_id = ? AND type = ${Telephony.Sms.MESSAGE_TYPE_INBOX} AND locked = 0 AND date >= ? AND date < ?"
        val smsArgs = arrayOf(threadId.toString(), from.toString(), before.toString())
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), sms, smsArgs, null)?.use { c -> while (c.moveToNext()) keys += "sms:${c.getLong(0)}" }
        resolver.delete(Telephony.Sms.CONTENT_URI, sms, smsArgs)
        // The MMS table keeps seconds
        val mms = "thread_id = ? AND msg_box = ${Telephony.Mms.MESSAGE_BOX_INBOX} AND locked = 0 AND date >= ? AND date < ?"
        val mmsArgs = arrayOf(threadId.toString(), (from / 1000).toString(), (before / 1000).toString())
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), mms, mmsArgs, null)?.use { c -> while (c.moveToNext()) keys += "mms:${c.getLong(0)}" }
        resolver.delete(Telephony.Mms.CONTENT_URI, mms, mmsArgs)
        return keys to hasMessages(threadId)
    }

    /** Whether [threadId] has any message. */
    /** Whether any SMS sits in the outbox (handed to the radio, its answer awaited). */
    fun hasOutbox(): Boolean = resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "${Telephony.Sms.TYPE} = ${Telephony.TextBasedSmsColumns.MESSAGE_TYPE_OUTBOX}", null, null)?.use { it.count > 0 } ?: false

    fun hasMessages(threadId: Long): Boolean {
        val left = resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "thread_id = ?", arrayOf(threadId.toString()), null)?.use { it.count > 0 } == true
        return left || resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "thread_id = ?", arrayOf(threadId.toString()), null)?.use { it.count > 0 } == true
    }

    /** The text of MMS [id] (its plain text parts), for the blocking rules' words. */
    fun mmsText(id: Long): String = buildString {
        resolver.query(MMS_PARTS, arrayOf("text"), "mid = ? AND ct = 'text/plain'", arrayOf(id.toString()), null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { if (isNotEmpty()) append('\n'); append(it) }
        }
    }

    /** The keys ("sms:12", "mms:7") of [threadId]'s messages up to [upTo]. */
    fun messageKeys(threadId: Long, upTo: Newest): List<String> {
        val keys = ArrayList<String>()
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND _id <= ?", arrayOf(threadId.toString(), upTo.sms.toString()), null)?.use { c -> while (c.moveToNext()) keys += "sms:${c.getLong(0)}" }
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND _id <= ?", arrayOf(threadId.toString(), upTo.mms.toString()), null)?.use { c -> while (c.moveToNext()) keys += "mms:${c.getLong(0)}" }
        return keys
    }

    /**
     * Mark as unread (SPEC §5.10): the newest received message of [threadId] becomes unread again – the list shows the conversation unread, with a count of one – and nothing else changes.
     */
    fun markUnread(threadId: Long): Boolean {
        fun newest(uri: Uri, selection: String): Pair<Long, Long>? = resolver.query(uri, arrayOf("_id", "date"), selection, arrayOf(threadId.toString()), "date DESC")?.use { c ->
            if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null
        }
        val sms = newest(Telephony.Sms.CONTENT_URI, "thread_id = ? AND type = ${Telephony.Sms.MESSAGE_TYPE_INBOX}")
        // The MMS table keeps seconds
        // As the unread counts take them: notifications and retrieved messages
        val mms = newest(Telephony.Mms.CONTENT_URI, "thread_id = ? AND msg_box = ${Telephony.Mms.MESSAGE_BOX_INBOX} AND m_type IN (130, 132)")?.let { (id, date) -> id to date * 1000 }
        val unread = ContentValues().apply { put("read", 0) }
        val changed = when {
            sms != null && (mms == null || sms.second >= mms.second) -> resolver.update(smsUri(sms.first), unread, null, null)
            mms != null -> resolver.update(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, mms.first), unread, null, null)
            else -> 0
        }
        // Said in the log (no content): a conversation with nothing received has nothing to mark, a refusal changes no row
        Log.i("MessageStore", "Mark as unread: received SMS ${sms != null}, MMS ${mms != null}, rows changed $changed")
        return changed > 0
    }

    /** The received messages still unread ("sms:12", "mms:7"), for Mark all as read's Undo. */
    fun unreadKeys(): Set<String> {
        val keys = HashSet<String>()
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "read = 0 AND type = ${Telephony.Sms.MESSAGE_TYPE_INBOX}", null, null)?.use { c -> while (c.moveToNext()) keys += "sms:${c.getLong(0)}" }
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "read = 0 AND msg_box = ${Telephony.Mms.MESSAGE_BOX_INBOX}", null, null)?.use { c -> while (c.moveToNext()) keys += "mms:${c.getLong(0)}" }
        return keys
    }

    /** Mark all as read (SPEC §5.2.5): every received message read and seen. */
    fun markAllRead() {
        val values = ContentValues().apply {
            put("read", 1)
            put("seen", 1)
        }
        resolver.update(Telephony.Sms.CONTENT_URI, values, "read = 0 OR seen = 0", null)
        resolver.update(Telephony.Mms.CONTENT_URI, values, "read = 0 OR seen = 0", null)
    }

    /** Mark all as read undone: [keys] unread again (as [unreadKeys] gave them). */
    fun markUnread(keys: Collection<String>) {
        val unread = ContentValues().apply { put("read", 0) }
        val sms = keys.filter { it.startsWith("sms:") }.mapNotNull { it.removePrefix("sms:").toLongOrNull() }
        val mms = keys.filter { it.startsWith("mms:") }.mapNotNull { it.removePrefix("mms:").toLongOrNull() }
        sms.chunked(MAX_IN).forEach { ids -> resolver.update(Telephony.Sms.CONTENT_URI, unread, "_id IN (${ids.joinToString(",")})", null) }
        mms.chunked(MAX_IN).forEach { ids -> resolver.update(Telephony.Mms.CONTENT_URI, unread, "_id IN (${ids.joinToString(",")})", null) }
    }

    fun smsUri(id: Long): Uri = Telephony.Sms.CONTENT_URI.buildUpon().appendPath(id.toString()).build()

    /** The thread of exactly these participants, made when there is none yet (`Threads.getOrCreateThreadId`). */
    fun threadFor(addresses: Set<String>): Long = Telephony.Threads.getOrCreateThreadId(context, addresses)

    /** Reads one message row of the joint SMS and MMS queries. */
    private class Row(private val c: Cursor, private val threadId: Long = -1L) {
        private val id = c.getColumnIndexOrThrow("_id")
        private val thread = c.getColumnIndex("thread_id")
        // Absent from the newest-per-thread query (its inner union lists only the tables' own columns): there an MMS is told by its m_type, which SMS rows lack
        private val transport = c.getColumnIndex("transport_type")
        private val date = c.getColumnIndexOrThrow("normalized_date")
        private val read = c.getColumnIndexOrThrow("read")
        private val subId = c.getColumnIndexOrThrow("sub_id")
        private val address = c.getColumnIndexOrThrow("address")
        private val body = c.getColumnIndexOrThrow("body")
        private val type = c.getColumnIndexOrThrow("type")
        private val status = c.getColumnIndexOrThrow("status")
        private val errorCode = c.getColumnIndexOrThrow("error_code")
        private val box = c.getColumnIndexOrThrow("msg_box")
        private val mType = c.getColumnIndexOrThrow("m_type")
        private val subject = c.getColumnIndexOrThrow("sub")
        private val subjectCharset = c.getColumnIndexOrThrow("sub_cs")
        private val size = c.getColumnIndexOrThrow("m_size")
        private val expiry = c.getColumnIndexOrThrow("exp")
        private val dateSent = c.getColumnIndexOrThrow("date_sent")

        fun message(threadIdColumn: Boolean): Message? {
            val rowId = c.getLong(id)
            val thread = if (threadIdColumn && thread >= 0) c.getLong(thread) else threadId
            val kind = if (transport >= 0) c.getString(transport) else if (c.isNull(mType)) "sms" else "mms"
            return when (kind) {
                "sms" -> {
                    val box = Box.ofSmsType(c.getInt(type))
                    Message(
                        key = "sms:$rowId", id = rowId, transport = Transport.SMS, threadId = thread, date = c.getLong(date), box = box,
                        sender = if (box == Box.INBOX) c.getString(address) else null, text = c.getString(body).orEmpty(), read = c.getInt(read) != 0,
                        delivery = if (c.isNull(status)) Delivery.NONE else Delivery.ofSmsStatus(c.getInt(status)), subId = c.getInt(subId), errorCode = c.getInt(errorCode),
                        sent = c.longOrNull(dateSent),
                    )
                }
                "mms" -> {
                    val box = Box.ofMmsBox(c.getInt(this.box))
                    // The expiry as the PDU gave it: an absolute time in seconds, or (from some carriers) seconds from the message's arrival
                    val expires = c.longOrNull(expiry)?.let { if (it < ABSOLUTE_SECONDS) c.getLong(date) + it * 1000 else it * 1000 }
                    val pending = if (c.getInt(mType) == M_NOTIFICATION_IND) PendingMms(c.longOrNull(size), expires) else null
                    Message(
                        key = "mms:$rowId", id = rowId, transport = Transport.MMS, threadId = thread, date = c.getLong(date), box = box, sender = null, text = "",
                        subject = decodeSubject(c.getString(subject), c.getInt(subjectCharset)), read = c.getInt(read) != 0, subId = c.getInt(subId), pending = pending,
                        sent = c.longOrNull(dateSent)?.let { it * 1000 },
                    )
                }
                else -> null
            }
        }

        private fun Cursor.longOrNull(column: Int): Long? = if (isNull(column)) null else getLong(column).takeIf { it > 0 }
    }

    private companion object {
        /** Room for a page of messages before it is read. */
        private const val PAGE_ROOM = 256

        val MMS_SMS: Uri = "content://mms-sms/".toUri()
        val SIMPLE_THREADS: Uri = Telephony.Threads.CONTENT_URI.buildUpon().appendQueryParameter("simple", "true").build()
        val CANONICAL_ADDRESSES: Uri = "content://mms-sms/canonical-addresses".toUri()
        val MMS_PARTS: Uri = "content://mms/part".toUri()

        fun threadUri(threadId: Long): Uri = Telephony.Threads.CONTENT_URI.buildUpon().appendPath(threadId.toString()).build()

        /** Columns of both tables in the joint queries; the other table's come back empty (`MmsSmsProvider`'s union columns). */
        val MESSAGE_COLUMNS = arrayOf(
            "_id", "thread_id", "transport_type", "normalized_date", "read", "sub_id",
            "address", "body", "type", "status", "error_code",
            "msg_box", "m_type", "sub", "sub_cs", "m_size", "exp", "date_sent",
        )

        /** The same for the newest message of each thread (`content://mms-sms/conversations`), which can't give `transport_type` (verified on the emulator, 29 Nov 2026: "no such column"). */
        val LATEST_COLUMNS = MESSAGE_COLUMNS.filter { it != "transport_type" }.toTypedArray()

        /** MMS message types (PDU): a notification of one waiting, and one retrieved. */
        const val M_NOTIFICATION_IND = 130
        const val M_RETRIEVE_CONF = 132

        /** Below this an MMS expiry is a relative one (2001-09-09 in seconds since 1970: no absolute expiry is that early). */
        const val ABSOLUTE_SECONDS = 1_000_000_000L

        /** PDU address type of the sender ("From"). */
        const val ADDRESS_FROM = 137

        /** IANA character set numbers (MIBenum) an MMS may carry beyond the Unicode ones, by Java name. */
        val MIB_NAMES = mapOf(5 to "ISO-8859-2", 6 to "ISO-8859-3", 7 to "ISO-8859-4", 8 to "ISO-8859-5", 12 to "ISO-8859-9", 17 to "Shift_JIS", 18 to "EUC-JP", 39 to "ISO-2022-JP", 2025 to "GB2312", 2026 to "Big5", 2084 to "KOI8-R", 2250 to "windows-1250", 2251 to "windows-1251", 2252 to "windows-1252")

        /** Ids per `IN (…)` list, under SQLite's limit on bound terms. */
        const val MAX_IN = 500

        /**
         * An MMS subject as the provider keeps it: the raw bytes as an ISO-8859-1 string (AOSP's
         * `PduPersister`), with their character set's IANA number beside; UTF-8 when it is unknown.
         */
        fun decodeSubject(stored: String?, mib: Int): String? {
            if (stored.isNullOrEmpty()) return null
            val charset = when (mib) {
                0, 106 -> Charsets.UTF_8
                3 -> Charsets.US_ASCII
                4 -> Charsets.ISO_8859_1
                1000, 1015 -> Charsets.UTF_16
                1013 -> Charsets.UTF_16BE
                1014 -> Charsets.UTF_16LE
                else -> MIB_NAMES[mib]?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
            }
            return String(stored.toByteArray(Charsets.ISO_8859_1), charset).trim().ifEmpty { null }
        }
    }
}

/** A file of a conversation (SPEC §5.6): an MMS part that isn't a picture, a video or the text, and its message. */
data class FilePart(val attachment: Attachment, val messageKey: String, val date: Long)
