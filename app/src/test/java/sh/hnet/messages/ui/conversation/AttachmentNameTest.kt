package sh.hnet.messages.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.messages.model.Attachment
import sh.hnet.messages.model.AttachmentKind

class AttachmentNameTest {
    private fun named(name: String) = Attachment(7, "application/pdf", AttachmentKind.FILE, name)

    @Test
    fun plainNameKept() = assertEquals("umowa_najmu_2026.pdf", Attachments.fileName(named("umowa_najmu_2026.pdf")))

    @Test
    fun noFolders() {
        assertEquals("_.._.._etc_passwd", Attachments.fileName(named("/../../etc/passwd")))
        assertEquals("a_b_c.txt", Attachments.fileName(named("a\\b:c.txt")))
    }

    @Test
    fun dotsTrimmed() = assertEquals("hidden", Attachments.fileName(named("..hidden.")))

    @Test
    fun longNameKeepsExtension() {
        val name = Attachments.fileName(named("x".repeat(300) + ".pdf"))
        assertEquals(100, name.length)
        assertTrue(name.endsWith(".pdf"))
    }

    @Test
    fun longNameInBytes() {
        val name = Attachments.fileName(named("漢".repeat(90) + ".pdf"))
        assertTrue(name.toByteArray().size <= 200)
        assertTrue(name.endsWith(".pdf"))
    }
}
