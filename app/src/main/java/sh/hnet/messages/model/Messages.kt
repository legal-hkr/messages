package sh.hnet.messages.model

/** How a message travels: the provider keeps SMS and MMS in two tables, and the conversation shows both. */
enum class Transport { SMS, MMS }

/**
 * Where a message stands, from the provider's SMS `type` or MMS `msg_box` (LOGIKA §6): received, sent,
 * still going (outbox), failed, waiting for service (queued). Drafts never reach the app's lists.
 */
enum class Box {
    INBOX, SENT, OUTBOX, FAILED, QUEUED, OTHER;

    val own: Boolean get() = this != INBOX && this != OTHER

    companion object {
        /** The SMS table's `type` (`Telephony.TextBasedSmsColumns.MESSAGE_TYPE_*`). */
        fun ofSmsType(type: Int): Box = when (type) {
            1 -> INBOX
            2 -> SENT
            4 -> OUTBOX
            5 -> FAILED
            6 -> QUEUED
            else -> OTHER
        }

        /** The MMS table's `msg_box` (`Telephony.BaseMmsColumns.MESSAGE_BOX_*`). */
        fun ofMmsBox(box: Int): Box = when (box) {
            1 -> INBOX
            2 -> SENT
            4 -> OUTBOX
            5 -> FAILED
            else -> OTHER
        }
    }
}

/** An SMS delivery report's state (`status`): none asked, waiting, delivered, failed. */
enum class Delivery {
    NONE, PENDING, DELIVERED, FAILED;

    companion object {
        /** The SMS table's `status`: -1 none, 0 complete, 32 pending, 64 failed (`STATUS_*`); raw TP-Status values as 3GPP TS 23.040 groups them (0–31 completed, 32–63 still trying, the rest failed). */
        fun ofSmsStatus(status: Int): Delivery = SendResults.delivery(status)
    }
}

/** What an attachment is, for the list's snippet and the bubble (SPEC §5.2.1). */
enum class AttachmentKind {
    PHOTO, VIDEO, AUDIO, CONTACT, FILE;

    companion object {
        /** By the part's MIME type; null for the parts that are no attachment (text, the SMIL layout). */
        fun of(contentType: String): AttachmentKind? {
            val type = contentType.lowercase()
            return when {
                type == "text/plain" || type == "application/smil" -> null
                type.startsWith("image/") -> PHOTO
                type.startsWith("video/") -> VIDEO
                type.startsWith("audio/") || type == "application/ogg" -> AUDIO
                type == "text/x-vcard" || type == "text/vcard" -> CONTACT
                else -> FILE
            }
        }
    }
}

/**
 * One MMS part that isn't text: a picture, a video, a voice note, a contact card, a file.
 *
 * @param id The part's row in `content://mms/part`, which also serves its data
 * @param name The file name the sender gave, if any
 */
data class Attachment(val id: Long, val contentType: String, val kind: AttachmentKind, val name: String?)

/** An MMS whose content isn't on the phone yet (a notification, `m_type` 130), SPEC §4.7. */
data class PendingMms(val size: Long?, val expiry: Long?)

/**
 * One message as the conversation shows it.
 *
 * @param key Stable across reads ("sms:12", "mms:7"): the provider's ids are per table
 * @param date When it was received or written, in milliseconds (MMS's seconds already multiplied)
 * @param sender The sender's address for a received message; null for one's own
 * @param text The SMS body, or the MMS's text parts joined
 * @param pending Set for an MMS not downloaded yet
 * @param sent When the sender's network says it went (a received message's `date_sent`), when known
 */
data class Message(
    val key: String,
    val id: Long,
    val transport: Transport,
    val threadId: Long,
    val date: Long,
    val box: Box,
    val sender: String?,
    val text: String,
    val subject: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val read: Boolean = true,
    val delivery: Delivery = Delivery.NONE,
    val subId: Int = -1,
    val pending: PendingMms? = null,
    val errorCode: Int = 0,
    val sent: Long? = null,
) {
    val own: Boolean get() = box.own

    /** A message in a normal state (sent or received) joins groups; the others stand alone (SPEC §4.1). */
    val settled: Boolean get() = box == Box.INBOX || box == Box.SENT
}

/**
 * One conversation as the list shows it.
 *
 * @param addresses The other participants, as the provider keeps them (one for a one-to-one conversation)
 * @param latest The newest message (its date orders the list: the provider's own thread date is the time of writing, LOGIKA §3.1)
 * @param unread Received messages not read yet
 */
data class Conversation(val threadId: Long, val addresses: List<String>, val latest: Message, val unread: Int) {
    val group: Boolean get() = addresses.size > 1
}
