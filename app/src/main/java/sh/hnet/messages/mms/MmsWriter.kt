package sh.hnet.messages.mms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import androidx.core.net.toUri
import java.io.File
import sh.hnet.messages.mms.pdu.CharacterSets
import sh.hnet.messages.mms.pdu.ContentType
import sh.hnet.messages.mms.pdu.EncodedStringValue
import sh.hnet.messages.mms.pdu.NotificationInd
import sh.hnet.messages.mms.pdu.PduBody
import sh.hnet.messages.mms.pdu.PduHeaders
import sh.hnet.messages.mms.pdu.PduPart
import sh.hnet.messages.mms.pdu.RetrieveConf
import sh.hnet.messages.mms.pdu.SendReq
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.OutgoingAttachment
import sh.hnet.messages.model.PolishLetters

/**
 * A received MMS not downloaded yet, as its notification row keeps it: where the carrier holds it, its transaction, the SIM it came on, its expiry (milliseconds; 0 unknown), thread and arrival (seconds, the provider's unit).
 */
data class PendingRow(val id: Long, val threadId: Long, val contentLocation: String, val transactionId: String, val subId: Int, val expiry: Long, val version: Int, val date: Long)

/**
 * Writes received MMS to the system's Telephony provider (LOGIKA §8: the default messaging app writes them; the system's MmsService doesn't), as AOSP's `PduPersister` lays them out: the `pdu` row, its addresses (`addr`) and its parts (`part`; text and SMIL in the row's `text`, other data in the part's own file). Blocking: off the main thread.
 */
class MmsWriter(private val context: Context) {
    private val resolver = context.contentResolver

    /**
     * Keeps a notification (m-notification-ind) as an inbox MMS of type 130 – the conversation's "Not downloaded" bubble – in the sender's thread, dated [arrived] (milliseconds). Null for one to skip: without a transaction or location, or repeated by the carrier (the same transaction, still waiting or already downloaded). Throws when the provider refuses it.
     */
    fun insertNotification(ind: NotificationInd, subId: Int, arrived: Long): PendingRow? {
        val transaction = ind.transactionId?.let { String(it, Charsets.ISO_8859_1) } ?: return null
        val location = ind.contentLocation?.let { String(it, Charsets.ISO_8859_1) } ?: return null
        if (pendingByTransaction(transaction) != null) return null
        // A retrieved MMS of the same transaction (written with the notification's): already here, the carrier repeated an old notification
        if (exists("${Telephony.Mms.TRANSACTION_ID} = ? AND ${Telephony.Mms.MESSAGE_TYPE} = ${PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF}", transaction)) return null
        val from = address(ind.from)
        val threadId = Telephony.Threads.getOrCreateThreadId(context, setOf(from.ifEmpty { UNKNOWN }))
        val now = arrived
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, threadId)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
            put(Telephony.Mms.MESSAGE_TYPE, PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND)
            put(Telephony.Mms.DATE, now / 1000)
            put(Telephony.Mms.CONTENT_LOCATION, location)
            put(Telephony.Mms.TRANSACTION_ID, transaction)
            put(Telephony.Mms.MMS_VERSION, ind.mmsVersion)
            put(Telephony.Mms.MESSAGE_SIZE, ind.messageSize)
            if (ind.expiry > 0) put(Telephony.Mms.EXPIRY, ind.expiry)
            ind.messageClass?.let { put(Telephony.Mms.MESSAGE_CLASS, String(it, Charsets.ISO_8859_1)) }
            ind.subject?.let { subject ->
                put(Telephony.Mms.SUBJECT, isoString(subject))
                put(Telephony.Mms.SUBJECT_CHARSET, subject.characterSet)
            }
            put(Telephony.Mms.READ, 0)
            put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.SUBSCRIPTION_ID, subId)
            put(Telephony.Mms.STATUS, STATUS_UNRETRIEVED)
        }
        val uri = resolver.insert(Telephony.Mms.Inbox.CONTENT_URI, values) ?: throw IllegalStateException("notification refused")
        val id = ContentUris.parseId(uri)
        insertAddress(id, from, PduHeaders.FROM, ind.from?.characterSet)
        return PendingRow(id, threadId, location, transaction, subId, ind.expiry * 1000, ind.mmsVersion, now / 1000)
    }

    /**
     * Writes a downloaded MMS (m-retrieve-conf) of notification [row] to the inbox in its conversation – the sender alone, or with a group the sender and everyone in To and Cc but the phone's own numbers – with its addresses and parts, dated when the notification came. Returns its row and thread; the one already written when the same message is there (a download repeated after the process ended, or the carrier's repeat). Throws when the provider refuses it.
     *
     * [own] are the phone's known numbers. The number of the SIM it came to is often unknown (Orange gives it only through IMS; [selfKnown] says): then, as AOSP's `PduPersister`, a single address in To and Cc is taken for it, so a one-to-one MMS stays in its conversation.
     */
    fun insertRetrieved(conf: RetrieveConf, row: PendingRow, own: Collection<String>, selfKnown: Boolean, region: String): Pair<Long, Long> {
        val messageId = conf.messageId?.let { String(it, Charsets.ISO_8859_1) }
        written(row.transactionId, messageId)?.let { return it }
        val from = address(conf.from)
        val recipients = (conf.to.orEmpty() + conf.cc.orEmpty()).map { address(it) }.filter { it.isNotEmpty() }
        val others = if (!selfKnown && recipients.size == 1) emptyList() else recipients.filter { number -> own.none { mine -> same(mine, number, region) } }
        val participants = (listOf(from) + others).filter { it.isNotEmpty() }.distinctBy { PhoneNumberUtils.normalizeNumber(it).ifEmpty { it } }
        val threadId = Telephony.Threads.getOrCreateThreadId(context, participants.ifEmpty { listOf(UNKNOWN) }.toSet())
        val body = conf.body
        val parts = (0 until (body?.partsNum ?: 0)).map { body!!.getPart(it) }
        // As AOSP: SMIL and one plain text at most
        val textOnly = parts.size <= 2 && parts.all { partType(it) == ContentType.TEXT_PLAIN || partType(it) == ContentType.APP_SMIL }
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, threadId)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
            put(Telephony.Mms.MESSAGE_TYPE, PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF)
            // When its notification arrived here (a download by hand days later doesn't move it), as an SMS; the sender's time apart
            put(Telephony.Mms.DATE, row.date)
            if (conf.date > 0) put(Telephony.Mms.DATE_SENT, conf.date)
            messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
            // The notification's transaction and location (Retrieve.conf's own transaction is optional and the MMSC's): a repeated notification is recognised by them
            put(Telephony.Mms.TRANSACTION_ID, row.transactionId)
            put(Telephony.Mms.CONTENT_LOCATION, row.contentLocation)
            conf.contentType?.let { put(Telephony.Mms.CONTENT_TYPE, String(it, Charsets.ISO_8859_1)) }
            conf.messageClass?.let { put(Telephony.Mms.MESSAGE_CLASS, String(it, Charsets.ISO_8859_1)) }
            conf.subject?.let { subject ->
                put(Telephony.Mms.SUBJECT, isoString(subject))
                put(Telephony.Mms.SUBJECT_CHARSET, subject.characterSet)
            }
            put(Telephony.Mms.MMS_VERSION, conf.mmsVersion)
            if (conf.priority > 0) put(Telephony.Mms.PRIORITY, conf.priority)
            put(Telephony.Mms.MESSAGE_SIZE, parts.sumOf { it.data?.size ?: 0 }.toLong())
            put(Telephony.Mms.TEXT_ONLY, if (textOnly) 1 else 0)
            put(Telephony.Mms.READ, 0)
            put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.SUBSCRIPTION_ID, row.subId)
        }
        val uri = resolver.insert(Telephony.Mms.Inbox.CONTENT_URI, values) ?: throw IllegalStateException("message refused")
        val id = ContentUris.parseId(uri)
        try {
            insertAddress(id, from, PduHeaders.FROM, conf.from?.characterSet)
            conf.to.orEmpty().forEach { insertAddress(id, address(it), PduHeaders.TO, it.characterSet) }
            conf.cc.orEmpty().forEach { insertAddress(id, address(it), PduHeaders.CC, it.characterSet) }
            parts.forEach { insertPart(id, it) }
        } catch (e: Exception) {
            // Half written: none of it stays, so the notification (and its Download) remains the way to it
            resolver.delete(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), null, null)
            throw e
        }
        return id to threadId
    }

    /**
     * Writes an MMS to send to the outbox of [threadId] (LOGIKA §8: the default messaging app writes what it sends): addressed To each of [recipients], with [subject], a layout (SMIL, as AOSP Messaging: phones without one show the parts as files), the [text] and the [attachments] (each with its prepared file), on [subId], dated [date] (milliseconds). Returns its row. Throws when the provider refuses it; a half-written one is removed.
     */
    fun insertOutgoing(threadId: Long, recipients: List<String>, subject: String?, text: String, attachments: List<Pair<OutgoingAttachment, File>>, subId: Int, date: Long): Long {
        val parts = outgoingParts(text, attachments)
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, threadId)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_OUTBOX)
            put(Telephony.Mms.MESSAGE_TYPE, PduHeaders.MESSAGE_TYPE_SEND_REQ)
            put(Telephony.Mms.DATE, date / 1000)
            put(Telephony.Mms.MMS_VERSION, PduHeaders.CURRENT_MMS_VERSION)
            put(Telephony.Mms.CONTENT_TYPE, ContentType.MMS_MULTIPART_RELATED)
            put(Telephony.Mms.MESSAGE_CLASS, PduHeaders.MESSAGE_CLASS_PERSONAL_STR)
            put(Telephony.Mms.PRIORITY, PduHeaders.PRIORITY_NORMAL)
            put(Telephony.Mms.DELIVERY_REPORT, PduHeaders.VALUE_NO)
            put(Telephony.Mms.READ_REPORT, PduHeaders.VALUE_NO)
            put(Telephony.Mms.EXPIRY, EXPIRY_SECONDS)
            subject?.takeIf { it.isNotBlank() }?.let {
                put(Telephony.Mms.SUBJECT, isoString(EncodedStringValue(CharacterSets.UTF_8, it)))
                put(Telephony.Mms.SUBJECT_CHARSET, CharacterSets.UTF_8)
            }
            put(Telephony.Mms.MESSAGE_SIZE, parts.sumOf { it.data?.size ?: 0 }.toLong())
            put(Telephony.Mms.TEXT_ONLY, if (attachments.isEmpty()) 1 else 0)
            put(Telephony.Mms.READ, 1)
            put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.SUBSCRIPTION_ID, subId)
        }
        val uri = resolver.insert(Telephony.Mms.Outbox.CONTENT_URI, values) ?: throw IllegalStateException("message refused")
        val id = ContentUris.parseId(uri)
        try {
            insertAddress(id, PduHeaders.FROM_INSERT_ADDRESS_TOKEN_STR, PduHeaders.FROM, CharacterSets.UTF_8, required = true)
            recipients.forEach { insertAddress(id, it, PduHeaders.TO, CharacterSets.UTF_8, required = true) }
            parts.forEach { insertPart(id, it) }
        } catch (e: Exception) {
            // Half written: removed; if even that fails, out of the outbox, so nothing ever sends it (its content is back in the composer)
            val removed = runCatching { resolver.delete(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), null, null) > 0 }.getOrDefault(false)
            if (!removed) runCatching { moveOutgoing(id, Telephony.Mms.MESSAGE_BOX_OUTBOX, Telephony.Mms.MESSAGE_BOX_FAILED) }
            throw e
        }
        return id
    }

    /**
     * The outgoing MMS [id] as the carrier gets it (M-Send.req): read back from the provider – its recipients, subject and parts –, so a retry, or a try after the process ended, sends what the bubble shows. Null when the row is gone or not one to send.
     */
    fun sendReq(id: Long): SendReq? {
        val recipients = ArrayList<String>()
        resolver.query("content://mms/$id/addr".toUri(), arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getInt(1) == PduHeaders.TO) c.getString(0)?.takeIf { it.isNotBlank() }?.let(recipients::add)
        }
        if (recipients.isEmpty()) return null
        var subject: EncodedStringValue? = null
        // The row read on its own: a message without a subject (its column empty) is still one to send (review: every MMS without one failed)
        val row = resolver.query(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), arrayOf(Telephony.Mms.SUBJECT, Telephony.Mms.SUBJECT_CHARSET), null, null, null) ?: return null
        row.use { c ->
            if (!c.moveToFirst()) return null
            val stored = c.getString(0)
            if (stored != null) subject = EncodedStringValue(c.getInt(1).takeIf { it != 0 } ?: CharacterSets.UTF_8, stored.toByteArray(Charsets.ISO_8859_1))
        }
        val body = PduBody()
        resolver.query("content://mms/$id/part".toUri(), PART_COLUMNS, null, null, "${Telephony.Mms.Part.SEQ} ASC, ${Telephony.Mms.Part._ID} ASC")?.use { c ->
            while (c.moveToNext()) {
                val partId = c.getLong(0)
                val type = c.getString(1) ?: continue
                val part = PduPart().apply {
                    contentType = type.toByteArray(Charsets.ISO_8859_1)
                    c.getString(2)?.let { name = it.toByteArray(Charsets.UTF_8) }
                    c.getString(3)?.let { contentLocation = it.toByteArray(Charsets.ISO_8859_1) }
                    c.getString(4)?.let { contentId = it.toByteArray(Charsets.ISO_8859_1) }
                    if (!c.isNull(5)) charset = c.getInt(5)
                    data = if (type == ContentType.TEXT_PLAIN || type == ContentType.APP_SMIL) {
                        c.getString(6).orEmpty().toByteArray(Charsets.UTF_8)
                    } else {
                        resolver.openInputStream(ContentUris.withAppendedId("content://mms/part".toUri(), partId))?.use { it.readBytes() } ?: return null
                    }
                }
                // The layout first, as AOSP Messaging sends it
                if (type == ContentType.APP_SMIL) body.addPart(0, part) else body.addPart(part)
            }
        }
        return SendReq().apply {
            recipients.forEach { addTo(EncodedStringValue(it)) }
            subject?.let { this.subject = it }
            date = System.currentTimeMillis() / 1000
            messageClass = PduHeaders.MESSAGE_CLASS_PERSONAL_STR.toByteArray(Charsets.ISO_8859_1)
            expiry = EXPIRY_SECONDS
            priority = PduHeaders.PRIORITY_NORMAL
            deliveryReport = PduHeaders.VALUE_NO
            readReport = PduHeaders.VALUE_NO
            this.body = body
            messageSize = (0 until body.partsNum).sumOf { body.getPart(it).data?.size ?: 0 }.toLong()
        }
    }

    /** The outgoing MMS [id] moved to [box] (sent or failed, or back to the outbox for a retry); with the carrier's Message-ID once sent. False when it was no longer where it was expected ([from]). */
    fun moveOutgoing(id: Long, from: Int, box: Int, messageId: String? = null): Boolean = moveOutgoing(id, listOf(from), box, messageId)

    /** As above, from any of [from]. */
    fun moveOutgoing(id: Long, from: List<Int>, box: Int, messageId: String? = null): Boolean {
        val values = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, box)
            messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
        }
        return resolver.update(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), values, "${Telephony.Mms.MESSAGE_BOX} IN (${from.joinToString(",")})", null) > 0
    }

    /** An MMS in the outbox: its row, thread, SIM, and when it was written (milliseconds). */
    data class OutboxRow(val id: Long, val threadId: Long, val subId: Int, val date: Long)

    /** Every MMS in the outbox, oldest first. */
    fun outbox(): List<OutboxRow> =
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.SUBSCRIPTION_ID, Telephony.Mms.DATE), "${Telephony.Mms.MESSAGE_BOX} = ${Telephony.Mms.MESSAGE_BOX_OUTBOX} AND ${Telephony.Mms.MESSAGE_TYPE} = ${PduHeaders.MESSAGE_TYPE_SEND_REQ}", null, "${Telephony.Mms.DATE} ASC")?.use { c ->
            buildList { while (c.moveToNext()) add(OutboxRow(c.getLong(0), c.getLong(1), c.getInt(2), c.getLong(3) * 1000)) }
        }.orEmpty()

    /** An outgoing MMS's thread, SIM and box; null when it is gone. */
    data class OutgoingRow(val threadId: Long, val subId: Int, val box: Int)

    fun outgoingRow(id: Long): OutgoingRow? =
        resolver.query(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), arrayOf(Telephony.Mms.THREAD_ID, Telephony.Mms.SUBSCRIPTION_ID, Telephony.Mms.MESSAGE_BOX), null, null, null)?.use { c ->
            if (c.moveToFirst()) OutgoingRow(c.getLong(0), c.getInt(1), c.getInt(2)) else null
        }

    /** Whether outgoing MMS [id] is still in the outbox (not sent, failed or deleted meanwhile). */
    fun inOutbox(id: Long): Boolean = outgoingRow(id)?.box == Telephony.Mms.MESSAGE_BOX_OUTBOX

    /** The text part, the attachments and their layout, as they are written and sent. */
    private fun outgoingParts(text: String, attachments: List<Pair<OutgoingAttachment, File>>): List<PduPart> {
        val parts = ArrayList<PduPart>()
        val slides = StringBuilder()
        attachments.forEachIndexed { index, (attachment, file) ->
            val extension = attachment.name.substringAfterLast('.', "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(5)
            // ASCII locations: the layout refers to them, and some phones read nothing else; the sender's name in the part's name
            val location = "${attachment.kind.name.lowercase()}${index}${if (extension.isEmpty()) "" else ".$extension"}"
            parts += PduPart().apply {
                // A text file goes as a file: as text/plain it would be taken (here and by the recipient) for the message's own text
                val type = if (attachment.contentType.startsWith("text/plain")) OCTET_STREAM else attachment.contentType
                contentType = type.toByteArray(Charsets.ISO_8859_1)
                contentLocation = location.toByteArray(Charsets.ISO_8859_1)
                contentId = "<$location>".toByteArray(Charsets.ISO_8859_1)
                // The name in ASCII (Polish letters without their marks, anything else "_"): a Text-string other phones and carriers read as such
                name = PolishLetters.plain(attachment.name).map { if (it.code in 0x20..0x7E) it else '_' }.joinToString("").toByteArray(Charsets.ISO_8859_1)
                data = file.readBytes()
            }
            val element = when (attachment.kind) {
                AttachmentKind.PHOTO -> "<img src=\"$location\" region=\"Image\"/>"
                AttachmentKind.VIDEO -> "<video src=\"$location\" region=\"Image\"/>"
                AttachmentKind.AUDIO -> "<audio src=\"$location\"/>"
                else -> "<ref src=\"$location\"/>"
            }
            val words = if (index == 0 && text.isNotEmpty()) "<text src=\"$TEXT_LOCATION\" region=\"Text\"/>" else ""
            // A voice note's slide lasts as long as the note: 5 s would cut it short in a player that follows the layout
            val duration = if (attachment.kind == AttachmentKind.AUDIO && attachment.durationMs > 0) attachment.durationMs else 5000
            slides.append("<par dur=\"${duration}ms\">").append(element).append(words).append("</par>")
        }
        if (attachments.isEmpty() && text.isNotEmpty()) slides.append("<par dur=\"5000ms\"><text src=\"$TEXT_LOCATION\" region=\"Text\"/></par>")
        if (text.isNotEmpty()) {
            parts.add(0, PduPart().apply {
                contentType = ContentType.TEXT_PLAIN.toByteArray(Charsets.ISO_8859_1)
                charset = CharacterSets.UTF_8
                contentLocation = TEXT_LOCATION.toByteArray(Charsets.ISO_8859_1)
                contentId = "<$TEXT_LOCATION>".toByteArray(Charsets.ISO_8859_1)
                data = text.toByteArray(Charsets.UTF_8)
            })
        }
        val smil = "<smil><head><layout><root-layout/><region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\"/><region id=\"Text\" fit=\"scroll\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/></layout></head><body>$slides</body></smil>"
        parts.add(0, PduPart().apply {
            contentType = ContentType.APP_SMIL.toByteArray(Charsets.ISO_8859_1)
            contentLocation = SMIL_LOCATION.toByteArray(Charsets.ISO_8859_1)
            contentId = "<$SMIL_LOCATION>".toByteArray(Charsets.ISO_8859_1)
            data = smil.toByteArray(Charsets.UTF_8)
        })
        return parts
    }

    /** The notification row [id], while it is one. */
    fun pending(id: Long): PendingRow? = query("${Telephony.Mms._ID} = ? AND ${Telephony.Mms.MESSAGE_TYPE} = ${PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND}", id.toString()).firstOrNull()

    /** Every MMS not downloaded yet, oldest first. */
    fun pendingAll(): List<PendingRow> = query("${Telephony.Mms.MESSAGE_TYPE} = ${PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND} AND ${Telephony.Mms.MESSAGE_BOX} = ${Telephony.Mms.MESSAGE_BOX_INBOX}")

    fun delete(id: Long) {
        resolver.delete(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id), null, null)
    }

    /** A downloaded message already written: by the notification's transaction, or by the carrier's Message-ID. */
    private fun written(transaction: String, messageId: String?): Pair<Long, Long>? {
        val type = "${Telephony.Mms.MESSAGE_TYPE} = ${PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF}"
        val (selection, args) = if (messageId != null) {
            "$type AND (${Telephony.Mms.TRANSACTION_ID} = ? OR ${Telephony.Mms.MESSAGE_ID} = ?)" to arrayOf(transaction, messageId)
        } else {
            "$type AND ${Telephony.Mms.TRANSACTION_ID} = ?" to arrayOf(transaction)
        }
        return resolver.query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID), selection, args, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null
        }
    }

    private fun pendingByTransaction(transaction: String): PendingRow? =
        query("${Telephony.Mms.TRANSACTION_ID} = ? AND ${Telephony.Mms.MESSAGE_TYPE} = ${PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND}", transaction).firstOrNull()

    private fun exists(selection: String, vararg args: String): Boolean =
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID), selection, arrayOf(*args), null)?.use { it.moveToFirst() } ?: false

    private fun query(selection: String, vararg args: String): List<PendingRow> {
        val columns = arrayOf(
            Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.CONTENT_LOCATION, Telephony.Mms.TRANSACTION_ID,
            Telephony.Mms.SUBSCRIPTION_ID, Telephony.Mms.EXPIRY, Telephony.Mms.MMS_VERSION, Telephony.Mms.DATE,
        )
        return resolver.query(Telephony.Mms.CONTENT_URI, columns, selection, arrayOf(*args), "${Telephony.Mms.DATE} ASC")?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val location = c.getString(2) ?: continue
                    add(PendingRow(c.getLong(0), c.getLong(1), location, c.getString(3).orEmpty(), c.getInt(4), c.getLong(5) * 1000, c.getInt(6), c.getLong(7)))
                }
            }
        }.orEmpty()
    }

    private fun insertAddress(id: Long, address: String, type: Int, charset: Int?, required: Boolean = false) {
        if (address.isEmpty()) return
        val values = ContentValues().apply {
            put(Telephony.Mms.Addr.ADDRESS, address)
            put(Telephony.Mms.Addr.TYPE, type)
            put(Telephony.Mms.Addr.CHARSET, charset ?: CharacterSets.DEFAULT_CHARSET)
        }
        val written = resolver.insert("content://mms/$id/addr".toUri(), values)
        // An outgoing message without its recipient could never go
        if (written == null && required) throw IllegalStateException("address refused")
    }

    /** One part: its headers in the row, a text or SMIL part's text in it too, any other data in the part's own file. */
    private fun insertPart(id: Long, part: PduPart) {
        val type = partType(part) ?: OCTET_STREAM
        val values = ContentValues().apply {
            put(Telephony.Mms.Part.CONTENT_TYPE, type)
            // The layout is no slide of its own (AOSP's PduPersister)
            if (type == ContentType.APP_SMIL) put(Telephony.Mms.Part.SEQ, -1)
            if (part.charset != 0) put(Telephony.Mms.Part.CHARSET, part.charset)
            part.name?.let { put(Telephony.Mms.Part.NAME, String(it, Charsets.UTF_8)) }
            part.filename?.let { put(Telephony.Mms.Part.FILENAME, String(it, Charsets.UTF_8)) }
            part.contentDisposition?.let { put(Telephony.Mms.Part.CONTENT_DISPOSITION, String(it, Charsets.ISO_8859_1)) }
            part.contentId?.let { put(Telephony.Mms.Part.CONTENT_ID, String(it, Charsets.ISO_8859_1)) }
            part.contentLocation?.let { put(Telephony.Mms.Part.CONTENT_LOCATION, String(it, Charsets.ISO_8859_1)) }
            if (isText(part)) put(Telephony.Mms.Part.TEXT, part.data?.let { String(it, part.javaCharset() ?: Charsets.UTF_8) }.orEmpty())
        }
        val uri = resolver.insert("content://mms/$id/part".toUri(), values) ?: throw IllegalStateException("part refused")
        if (!isText(part)) {
            val data = part.data ?: return
            resolver.openOutputStream(uri)?.use { it.write(data) } ?: throw IllegalStateException("part file refused")
        }
    }

    private fun isText(part: PduPart): Boolean {
        val type = partType(part) ?: return false
        // text/html stays a file: the app lists it as an attachment, opened in another app
        return type == ContentType.TEXT_PLAIN || type == ContentType.APP_SMIL
    }

    /** The part's type, lower case; "image/jpg" (no such type on Android) as "image/jpeg", as AOSP. */
    private fun partType(part: PduPart): String? = part.contentType?.let { String(it, Charsets.ISO_8859_1) }?.lowercase()?.let { if (it == IMAGE_JPG) IMAGE_JPEG else it }

    /** Two numbers of one phone: in any format, a national one read in the phone's [region]. */
    private fun same(a: String, b: String, region: String): Boolean = PhoneNumberUtils.areSamePhoneNumber(a, b, region.lowercase()) || a.equals(b, ignoreCase = true)

    /** A subject as the provider keeps it (AOSP's `PduPersister.toIsoString`): its raw bytes as ISO-8859-1, read back with its charset by [sh.hnet.messages.provider.MessageStore]. */
    private fun isoString(value: EncodedStringValue): String = String(value.textString, Charsets.ISO_8859_1)

    companion object {
        /** An address without its "/TYPE=PLMN" suffix; empty for none or the composer's "insert-address-token". */
        fun address(value: EncodedStringValue?): String {
            val text = value?.string?.trim().orEmpty()
            if (text.isEmpty() || text == INSERT_ADDRESS_TOKEN) return ""
            return text.substringBefore("/TYPE=")
        }

        /** The address standing in for a sender the carrier didn't give (a thread needs one). */
        private const val UNKNOWN = "Unknown"

        private const val INSERT_ADDRESS_TOKEN = "insert-address-token"

        private const val TEXT_LOCATION = "text.txt"
        private const val SMIL_LOCATION = "smil.xml"

        /** How long the carrier keeps a sent MMS for its recipient: a week, as AOSP Messaging asks. */
        private const val EXPIRY_SECONDS = 7 * 24 * 60 * 60L

        private val PART_COLUMNS = arrayOf(
            Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.NAME, Telephony.Mms.Part.CONTENT_LOCATION,
            Telephony.Mms.Part.CONTENT_ID, Telephony.Mms.Part.CHARSET, Telephony.Mms.Part.TEXT,
        )

        private const val OCTET_STREAM = "application/octet-stream"
        private const val IMAGE_JPG = "image/jpg"
        private const val IMAGE_JPEG = "image/jpeg"

        /** `Mms.STATUS` of a notification not downloaded yet (AOSP's `STATUS_UNRETRIEVED`). */
        const val STATUS_UNRETRIEVED = 0x80
    }
}
