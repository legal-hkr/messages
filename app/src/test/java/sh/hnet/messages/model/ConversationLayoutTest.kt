package sh.hnet.messages.model

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationLayoutTest {
    private val zone = ZoneId.of("Europe/Warsaw")

    private fun at(day: Int, hour: Int, minute: Int, second: Int = 0) = LocalDateTime.of(2026, 11, day, hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    private var next = 1L

    private fun received(date: Long, from: String = "+48601234567") = Message("sms:${next}", next++, Transport.SMS, 1, date, Box.INBOX, from, "x")

    private fun sent(date: Long, box: Box = Box.SENT) = Message("sms:${next}", next++, Transport.SMS, 1, date, box, null, "x")

    private fun bubbles(items: List<ConversationItem>) = items.filterIsInstance<ConversationItem.Bubble>().map { it.position }

    @Test
    fun messagesWithinThreeMinutesFromTheSameSenderFormOneGroup() {
        val items = ConversationLayout.items(listOf(received(at(29, 10, 0)), received(at(29, 10, 2)), received(at(29, 10, 4, 59))), zone, group = false)
        assertEquals(listOf(GroupPosition.FIRST, GroupPosition.MIDDLE, GroupPosition.LAST), bubbles(items))
    }

    @Test
    fun threeMinutesOrMoreStartsANewGroup() {
        val items = ConversationLayout.items(listOf(received(at(29, 10, 0)), received(at(29, 10, 3))), zone, group = false)
        assertEquals(listOf(GroupPosition.SINGLE, GroupPosition.SINGLE), bubbles(items))
    }

    @Test
    fun aChangeOfSenderStartsANewGroup() {
        val items = ConversationLayout.items(listOf(received(at(29, 10, 0)), sent(at(29, 10, 1)), received(at(29, 10, 1), from = "+48 601 234 567")), zone, group = false)
        assertEquals(listOf(GroupPosition.SINGLE, GroupPosition.SINGLE, GroupPosition.SINGLE), bubbles(items))
    }

    @Test
    fun theSameNumberWrittenDifferentlyIsTheSameSender() {
        val items = ConversationLayout.items(listOf(received(at(29, 10, 0)), received(at(29, 10, 1), from = "+48 601-234-567")), zone, group = true)
        assertEquals(listOf(GroupPosition.FIRST, GroupPosition.LAST), bubbles(items))
    }

    @Test
    fun inAOneToOneConversationAnMmsWithoutSenderJoinsTheSms() {
        val mms = received(at(29, 10, 1)).copy(key = "mms:99", transport = Transport.MMS, sender = null)
        val items = ConversationLayout.items(listOf(received(at(29, 10, 0)), mms), zone, group = false)
        assertEquals(listOf(GroupPosition.FIRST, GroupPosition.LAST), bubbles(items))
    }

    @Test
    fun aFailedMessageStandsAlone() {
        val items = ConversationLayout.items(listOf(sent(at(29, 10, 0)), sent(at(29, 10, 1), Box.FAILED), sent(at(29, 10, 2))), zone, group = false)
        assertEquals(listOf(GroupPosition.SINGLE, GroupPosition.SINGLE, GroupPosition.SINGLE), bubbles(items))
    }

    @Test
    fun midnightSeparatesDaysAndGroups() {
        val items = ConversationLayout.items(listOf(received(at(28, 23, 59)), received(at(29, 0, 0, 30))), zone, group = false)
        assertEquals(4, items.size)
        assertTrue(items[0] is ConversationItem.Day)
        assertTrue(items[2] is ConversationItem.Day)
        assertEquals(listOf(GroupPosition.SINGLE, GroupPosition.SINGLE), bubbles(items))
    }

    @Test
    fun inAGroupTheSenderShowsOverItsGroupsFirstBubbleOnly() {
        val items = ConversationLayout.items(listOf(received(at(29, 10, 0)), received(at(29, 10, 1)), sent(at(29, 10, 2))), zone, group = true)
            .filterIsInstance<ConversationItem.Bubble>()
        assertTrue(items[0].showSender)
        assertFalse(items[1].showSender)
        assertFalse(items[2].showSender)
    }

    @Test
    fun aSimChangeIsMarkedWithTwoSimsAndStartsAGroup() {
        val a = received(at(30, 9, 0)).copy(subId = 1)
        val b = received(at(30, 9, 1)).copy(subId = 2)
        val c = sent(at(30, 9, 2)).copy(subId = 2)
        val items = ConversationLayout.items(listOf(a, b, c), zone, group = false, twoSims = true)
        assertEquals(listOf("day", "bubble", "sim", "bubble", "bubble"), items.map { when (it) { is ConversationItem.Day -> "day"; is ConversationItem.SimChange -> "sim"; is ConversationItem.Bubble -> "bubble" } })
        assertEquals(2, (items[2] as ConversationItem.SimChange).subId)
        assertEquals(listOf(GroupPosition.SINGLE, GroupPosition.SINGLE, GroupPosition.SINGLE), bubbles(items))
    }

    @Test
    fun noSimSeparatorWithOneSimOrOneSimUsed() {
        val a = received(at(30, 9, 0)).copy(subId = 1)
        val b = received(at(30, 9, 1)).copy(subId = 2)
        assertEquals(0, ConversationLayout.items(listOf(a, b), zone, group = false, twoSims = false).count { it is ConversationItem.SimChange })
        val c = received(at(30, 9, 2)).copy(subId = 1)
        assertEquals(0, ConversationLayout.items(listOf(a, c), zone, group = false, twoSims = true).count { it is ConversationItem.SimChange })
    }

    @Test
    fun noGroupRunsAcrossASimSeparatorPastAnUnknownSim() {
        val a = received(at(30, 9, 0)).copy(subId = 1)
        val b = received(at(30, 9, 1)).copy(subId = -1)
        val c = received(at(30, 9, 2)).copy(subId = 2)
        val items = ConversationLayout.items(listOf(a, b, c), zone, group = false, twoSims = true)
        assertEquals(ConversationItem.SimChange(2, c.key), items[3])
        assertEquals(listOf(GroupPosition.FIRST, GroupPosition.LAST, GroupPosition.SINGLE), bubbles(items))
    }

    @Test
    fun theDayComesBeforeTheSim() {
        val a = received(at(29, 23, 59)).copy(subId = 1)
        val b = received(at(30, 0, 1)).copy(subId = 2)
        val items = ConversationLayout.items(listOf(a, b), zone, group = false, twoSims = true)
        assertEquals(ConversationItem.Day(java.time.LocalDate.of(2026, 11, 30)), items[2])
        assertEquals(ConversationItem.SimChange(2, b.key, afterDay = true), items[3])
    }
}
