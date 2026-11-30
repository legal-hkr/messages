package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private fun number(n: String) = ContactNumber(n, n, 2, null, false)

    private val anna = Recipient(1, "a", "Anna Łukasik", listOf("Anna", "Łukasik", "Ania"), listOf(number("+48 602 114 870")))
    private val marek = Recipient(2, "m", "Marek Wiśniewski", listOf("Marek", "Wiśniewski"), listOf(number("+48 691 002 345"), number("+48 42 630 11 20")))

    @Test
    fun namesMatchAtWordStartsWithoutPolishMarks() {
        assertEquals(listOf(1L), Search.find(listOf(anna, marek), "luk", "48").map { it.recipient.contactId })
        assertEquals(listOf(2L), Search.find(listOf(anna, marek), "wisn", "48").map { it.recipient.contactId })
        // A mark typed is compared exactly: "wiś" finds Wiśniewski, "łuk" only Łukasik and "luk" both ways
        assertEquals(listOf(2L), Search.find(listOf(anna, marek), "wiś", "48").map { it.recipient.contactId })
        assertEquals(listOf(1L), Search.find(listOf(anna, marek), "łuk", "48").map { it.recipient.contactId })
        assertTrue(Search.find(listOf(anna, marek), "nna", "48").isEmpty())
    }

    @Test
    fun nicknamesFindAfterTheShownName() {
        val found = Search.find(listOf(anna, marek), "ania", "48")
        assertEquals(listOf(1L), found.map { it.recipient.contactId })
        assertEquals(null, found.single().range)
    }

    @Test
    fun numbersMatchWithAndWithoutTheCountryCode() {
        val found = Search.find(listOf(anna, marek), "630 11", "48").single()
        assertEquals(2L, found.recipient.contactId)
        assertEquals("+48 42 630 11 20", found.number?.number)
        assertEquals(1L, Search.find(listOf(anna, marek), "+48602", "48").single().recipient.contactId)
        assertEquals(1L, Search.find(listOf(anna, marek), "0048 602", "48").single().recipient.contactId)
    }

    @Test
    fun aTrunkZeroMatchesOnlyTheNationalStart() {
        val cologne = Recipient(3, "k", "Köln", emptyList(), listOf(number("+49 221 1234567")))
        val other = Recipient(4, "o", "Other", emptyList(), listOf(number("+49 30 9221 555")))
        assertEquals(listOf(3L), Search.find(listOf(cologne, other), "0221", "49", "0").map { it.recipient.contactId })
        // Poland has no trunk prefix: "0602" is just digits
        assertTrue(Search.find(listOf(anna), "0602", "48", null).isEmpty())
    }

    @Test
    fun anEmptyQueryGivesEveryone() {
        assertEquals(2, Search.find(listOf(anna, marek), "  ", "48").size)
    }

    @Test
    fun numberQueriesAreDigitsAndTheirSigns() {
        assertTrue(Search.isNumberQuery("601 234 56"))
        assertTrue(Search.isNumberQuery("+48 (601)"))
        assertFalse(Search.isNumberQuery("Anna 6"))
        assertFalse(Search.isNumberQuery("+ -"))
    }
}
