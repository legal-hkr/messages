package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionsTest {
    @Test
    fun englishForms() {
        assertEquals(ParsedReaction("👍", "See you at 7"), Reactions.parse("Liked “See you at 7”"))
        assertEquals(ParsedReaction("❤️", "Thanks!"), Reactions.parse("Loved \"Thanks!\""))
        assertEquals(ParsedReaction("😂", "lol"), Reactions.parse("Laughed at “lol”"))
        assertEquals(ParsedReaction("‼️", "Now"), Reactions.parse("Emphasized “Now”"))
        assertEquals(ParsedReaction("🎉", "We won"), Reactions.parse("Reacted 🎉 to “We won”"))
        assertEquals(ParsedReaction("❤️", "Thanks!", removed = true), Reactions.parse("Removed a heart from “Thanks!”"))
        assertEquals(ParsedReaction("🎉", "We won", removed = true), Reactions.parse("Removed 🎉 from “We won”"))
    }

    @Test
    fun polishForms() {
        assertEquals(ParsedReaction("👍", "Będę o 7"), Reactions.parse("Polubiono „Będę o 7”"))
        assertEquals(ParsedReaction("👎", "Jutro"), Reactions.parse("Nie podoba się „Jutro”"))
        assertEquals(ParsedReaction("😮", "Wygraliśmy"), Reactions.parse("Zareagowano 😮 na „Wygraliśmy”"))
        assertEquals(ParsedReaction("👍", "Będę o 7", removed = true), Reactions.parse("Usunięto polubienie z „Będę o 7”"))
    }

    @Test
    fun notReactions() {
        assertNull(Reactions.parse("Liked it a lot"))
        assertNull(Reactions.parse("He said “hello”"))
        assertNull(Reactions.parse("Liked “”"))
        assertNull(Reactions.parse("Liked an image"))
        // Ending with a quote mark and nothing opened (review: crashed the list)
        assertNull(Reactions.parse("Meet at James'"))
        assertNull(Reactions.parse("Screen is 27\""))
        assertNull(Reactions.parse("Liked '"))
        assertNull(Reactions.parse("Liked “"))
        // A word, not an emoji; a removal of something unknown
        assertNull(Reactions.parse("Reacted badly to “X”"))
        assertNull(Reactions.parse("Removed the thing from “X”"))
    }

    @Test
    fun quotes() {
        assertTrue(Reactions.quotes("See you at 7", "See you at 7"))
        assertTrue(Reactions.quotes("See you  at\n7", "See you at 7"))
        assertTrue(Reactions.quotes("A long message that goes on…", "A long message that goes on and on"))
        assertTrue(Reactions.quotes("A long message...", "A long message that goes on"))
        assertFalse(Reactions.quotes("See you", "See you at 7"))
        assertFalse(Reactions.quotes("…", "Anything"))
    }

    private var next = 0L
    private fun message(text: String, own: Boolean, sender: String? = null): Message {
        next++
        return Message("sms:$next", next, Transport.SMS, 1, next * 1000, if (own) Box.SENT else Box.INBOX, sender, text)
    }

    @Test
    fun appliedToTheNamedMessage() {
        val mine = message("See you at 7", own = true)
        val other = message("OK", own = false)
        val liked = message("Liked “See you at 7”", own = false)
        val unknown = message("Loved “Something else”", own = false)
        val applied = Reactions.apply(listOf(mine, other, liked, unknown), single = "+48600111222")
        assertEquals(listOf(mine, other, unknown), applied.messages)
        assertEquals(listOf(Reaction("+48600111222", "👍", liked.key, liked.text, liked.date)), applied.reactions[mine.key])
    }

    @Test
    fun removalsAndReplacements() {
        val mine = message("Thanks!", own = true)
        val loved = message("Loved “Thanks!”", own = false)
        val again = message("Loved “Thanks!”", own = false)
        val removed = message("Removed a heart from “Thanks!”", own = false)
        val applied = Reactions.apply(listOf(mine, loved, again, removed), single = "+48600111222")
        assertEquals(listOf(mine), applied.messages)
        assertNull(applied.reactions[mine.key])
        val two = Reactions.apply(listOf(mine, loved, again), single = "+48600111222")
        assertEquals(1, two.reactions[mine.key]?.size)
    }

    @Test
    fun groupsByPerson() {
        val mine = message("Dinner?", own = true)
        val a = message("Liked “Dinner?”", own = false, sender = "+48601")
        val b = message("Liked “Dinner?”", own = false, sender = "+48602")
        val applied = Reactions.apply(listOf(mine, a, b), single = null)
        assertEquals(listOf("+48601", "+48602"), applied.reactions[mine.key]?.map { it.reactor })
    }

    @Test
    fun exactBeforeBeginning() {
        val exact = message("Wait…", own = true)
        val longer = message("Wait for me", own = true)
        val liked = message("Liked “Wait…”", own = false)
        assertEquals(setOf(exact.key), Reactions.apply(listOf(exact, longer, liked), single = "+48600111222").reactions.keys)
    }

    @Test
    fun onePerPersonAndKinds() {
        val mine = message("Hi", own = true)
        val loved = message("Loved “Hi”", own = false)
        val laughed = message("Laughed at “Hi”", own = false)
        val applied = Reactions.apply(listOf(mine, loved, laughed), single = "+48600111222")
        assertEquals(listOf("😂"), applied.reactions[mine.key]?.map { it.emoji })
        // Every message taken for it, the replaced one too: deleted with it
        assertEquals(listOf(loved.key, laughed.key), applied.consumed[mine.key])
        assertEquals(mine.key, applied.targets[loved.key])
        // "❤" and "❤️" are one kind
        val heart = message("Reacted ❤️ to “Hi”", own = false)
        val off = message("Removed ❤ from “Hi”", own = false)
        assertNull(Reactions.apply(listOf(mine, heart, off), single = "+48600111222").reactions[mine.key])
    }

    @Test
    fun theConversationsAddressForOneToOne() {
        val mine = message("Hi", own = true)
        val liked = message("Liked “Hi”", own = false, sender = "600111222")
        assertEquals("+48600111222", Reactions.apply(listOf(mine, liked), single = "+48600111222").reactions[mine.key]?.single()?.reactor)
    }

    @Test
    fun onlyWithinTheWindow() {
        val target = message("Old one", own = true)
        val filler = List(Reactions.WINDOW) { message("m$it", own = true) }
        val liked = message("Liked “Old one”", own = false)
        val applied = Reactions.apply(listOf(target) + filler + liked, single = "+48600111222")
        assertTrue(liked in applied.messages)
    }
}
