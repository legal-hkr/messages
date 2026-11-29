package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SnippetsTest {
    private fun message(box: Box, text: String = "Hello\n  there", sender: String? = if (box == Box.INBOX) "+48601234567" else null, attachments: List<Attachment> = emptyList(), pending: PendingMms? = null) =
        Message("sms:1", 1, Transport.SMS, 1, 0, box, sender, text, attachments = attachments, pending = pending)

    @Test
    fun statesWinOverTheText() {
        assertEquals(Snippet.Failed, Snippets.of(message(Box.FAILED), group = false))
        assertEquals(Snippet.Sending, Snippets.of(message(Box.OUTBOX), group = false))
        assertEquals(Snippet.Queued, Snippets.of(message(Box.QUEUED), group = false))
        assertEquals(Snippet.NotDownloaded, Snippets.of(message(Box.INBOX, pending = PendingMms(1000, null)), group = false))
    }

    @Test
    fun whoWroteIsNamedOnlyWhenNeeded() {
        assertEquals(Snippet.Content(Who.You, "Hello there", null), Snippets.of(message(Box.SENT), group = false))
        assertEquals(Snippet.Content(Who.Nobody, "Hello there", null), Snippets.of(message(Box.INBOX), group = false))
        assertEquals(Snippet.Content(Who.Member("+48601234567"), "Hello there", null), Snippets.of(message(Box.INBOX), group = true))
    }

    @Test
    fun anAttachmentGivesItsKind() {
        val photo = Attachment(5, "image/jpeg", AttachmentKind.PHOTO, null)
        assertEquals(Snippet.Content(Who.Nobody, "", AttachmentKind.PHOTO), Snippets.of(message(Box.INBOX, text = "", attachments = listOf(photo)), group = false))
    }

    @Test
    fun attachmentKindsByType() {
        assertEquals(AttachmentKind.PHOTO, AttachmentKind.of("image/png"))
        assertEquals(AttachmentKind.VIDEO, AttachmentKind.of("video/3gpp"))
        assertEquals(AttachmentKind.AUDIO, AttachmentKind.of("audio/amr"))
        assertEquals(AttachmentKind.CONTACT, AttachmentKind.of("text/x-vCard"))
        assertEquals(AttachmentKind.FILE, AttachmentKind.of("application/pdf"))
        assertEquals(null, AttachmentKind.of("application/smil"))
        assertEquals(null, AttachmentKind.of("text/plain"))
    }
}
