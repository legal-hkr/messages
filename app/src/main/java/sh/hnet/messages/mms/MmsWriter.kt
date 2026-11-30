package sh.hnet.messages.mms

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import androidx.core.net.toUri
import sh.hnet.messages.mms.pdu.CharacterSets
import sh.hnet.messages.mms.pdu.ContentType
import sh.hnet.messages.mms.pdu.EncodedStringValue
import sh.hnet.messages.mms.pdu.NotificationInd
import sh.hnet.messages.mms.pdu.PduHeaders
import sh.hnet.messages.mms.pdu.PduPart
import sh.hnet.messages.mms.pdu.RetrieveConf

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

    private fun insertAddress(id: Long, address: String, type: Int, charset: Int?) {
        if (address.isEmpty()) return
        val values = ContentValues().apply {
            put(Telephony.Mms.Addr.ADDRESS, address)
            put(Telephony.Mms.Addr.TYPE, type)
            put(Telephony.Mms.Addr.CHARSET, charset ?: CharacterSets.DEFAULT_CHARSET)
        }
        resolver.insert("content://mms/$id/addr".toUri(), values)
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

        private const val OCTET_STREAM = "application/octet-stream"
        private const val IMAGE_JPG = "image/jpg"
        private const val IMAGE_JPEG = "image/jpeg"

        /** `Mms.STATUS` of a notification not downloaded yet (AOSP's `STATUS_UNRETRIEVED`). */
        const val STATUS_UNRETRIEVED = 0x80
    }
}
