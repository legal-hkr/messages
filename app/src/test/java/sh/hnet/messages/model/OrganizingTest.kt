package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.messages.data.ConversationFlags

class OrganizingTest {
    @Test
    fun aNewMessageBringsAnArchivedConversationBack() {
        val flags = ConversationFlags("+48600111222", archivedAt = 1_000)
        assertTrue(flags.archived(latest = 1_000))
        assertFalse(flags.archived(latest = 1_001))
        assertFalse(ConversationFlags("+48600111222").archived(latest = 0))
    }

    @Test
    fun muteEndsByItself() {
        val now = 10_000_000L
        val hour = ConversationFlags("a", mutedUntil = MuteFor.HOUR.until(now))
        assertTrue(hour.muted(now + 59 * 60 * 1000))
        assertFalse(hour.muted(now + 60 * 60 * 1000))
        assertTrue(ConversationFlags("a", mutedUntil = MuteFor.UNTIL_TURNED_OFF.until(now)).muted(Long.MAX_VALUE - 1))
        assertEquals(now + 8 * 60 * 60 * 1000, MuteFor.EIGHT_HOURS.until(now))
    }

    @Test
    fun fiveConversationsCanBePinned() {
        assertTrue(Organizing.canPin(pinned = 3, adding = 2))
        assertFalse(Organizing.canPin(pinned = 4, adding = 2))
    }

    @Test
    fun aRowWithNothingSetIsEmpty() {
        assertTrue(ConversationFlags("a").empty)
        assertFalse(ConversationFlags("a", pinned = true).empty)
    }
}
