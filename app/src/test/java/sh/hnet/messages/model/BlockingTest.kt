package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockingTest {
    private val number = IncomingSender(AddressKind.NUMBER, international = "+447700900101", country = "GB")

    @Test
    fun noRulesCatchNothing() {
        assertNull(Screening.decide(BlockingRules(), number))
        assertFalse(BlockingRules().active)
    }

    @Test
    fun unknownCatchesNumbersNotContacts() {
        val rules = BlockingRules(unknown = true)
        assertEquals(RuleReason.Unknown, Screening.decide(rules, number))
        assertNull(Screening.decide(rules, number.copy(contact = true)))
        // Without the contacts no number is told apart from a contact's
        assertNull(Screening.decide(rules, number.copy(contactsKnown = false)))
        // Not names or short codes: they have rules of their own
        assertNull(Screening.decide(rules, IncomingSender(AddressKind.NAME)))
        assertNull(Screening.decide(rules, IncomingSender(AddressKind.SHORT_CODE)))
    }

    @Test
    fun neverEmergencyWrittenOrNotSpam() {
        val rules = BlockingRules(unknown = true, words = listOf("win"))
        assertNull(Screening.decide(rules, number.copy(emergency = true)))
        assertNull(Screening.decide(rules, number.copy(written = true)))
        assertNull(Screening.decide(rules, number.copy(notSpam = true)))
    }

    @Test
    fun namesAndShortCodes() {
        assertEquals(RuleReason.Name, Screening.decide(BlockingRules(names = true), IncomingSender(AddressKind.NAME, contactsKnown = false)))
        assertEquals(RuleReason.ShortCode, Screening.decide(BlockingRules(shortCodes = true), IncomingSender(AddressKind.SHORT_CODE)))
        assertNull(Screening.decide(BlockingRules(shortCodes = true), IncomingSender(AddressKind.SHORT_CODE, contactsKnown = false)))
        assertNull(Screening.decide(BlockingRules(names = true), IncomingSender(AddressKind.SHORT_CODE)))
    }

    @Test
    fun longestPrefixThenCountry() {
        val rules = BlockingRules(unknown = true, numbers = listOf(NumberRule.Country("GB"), NumberRule.Prefix("+44"), NumberRule.Prefix("+447700")))
        assertEquals(RuleReason.Prefix("+447700"), Screening.decide(rules, number))
        assertEquals(RuleReason.Country("GB"), Screening.decide(BlockingRules(numbers = listOf(NumberRule.Country("GB"))), number))
        assertNull(Screening.decide(BlockingRules(numbers = listOf(NumberRule.Prefix("+48"))), number))
    }

    @Test
    fun wordsWholeAndFolded() {
        assertTrue(Words.contains("You WIN a prize!", "win"))
        assertTrue(Words.contains("Dopłata: kliknij", "doplata"))
        assertTrue(Words.contains("Odbierz nagrodę teraz", "nagrode teraz"))
        assertFalse(Words.contains("Open the window", "win"))
        assertFalse(Words.contains("winner", "win"))
        // An edge that is no letter needs no boundary; a phrase across line breaks and double spaces (review)
        assertTrue(Words.contains("Only today 100%off", "100%"))
        assertTrue(Words.contains("Visit x.pl now", ".pl"))
        assertTrue(Words.contains("click\nhere", "click here"))
        assertTrue(Words.contains("click   here", "click here"))
        val rules = BlockingRules(words = listOf("dopłata"))
        assertEquals(RuleReason.Word("dopłata"), Screening.decide(rules, number.copy(text = "DOPLATA 2 zł")))
        assertEquals(RuleReason.Word("dopłata"), Screening.decide(rules, IncomingSender(AddressKind.NAME, contactsKnown = false, text = "Dopłata")))
    }

    @Test
    fun storedRulesAndReasonsRoundTrip() {
        val numbers = listOf(NumberRule.Prefix("+4822800"), NumberRule.Country("GB"))
        assertEquals(numbers, BlockingRules.decodeNumbers(BlockingRules.encodeNumbers(numbers)))
        assertEquals(emptyList<NumberRule>(), BlockingRules.decodeNumbers("X 1\nP 48\nC GBR"))
        assertEquals(listOf("win", "click here"), BlockingRules.decodeWords(BlockingRules.encodeWords(listOf("win", "click here"))))
        listOf(RuleReason.Unknown, RuleReason.Name, RuleReason.ShortCode, RuleReason.Prefix("+44"), RuleReason.Country("NG"), RuleReason.Word("a b")).forEach {
            assertEquals(it, RuleReason.decode(it.encode()))
        }
        assertEquals(RuleReason.Unknown, RuleReason.decode("later-kind"))
        assertEquals(RuleReason.Unknown, RuleReason.decode("c:x"))
    }

    @Test
    fun prefixesAsTyped() {
        assertEquals("+4822800", RulePrefixes.parse("22 800", "PL"))
        assertEquals("+44", RulePrefixes.parse("+44", "PL"))
        assertEquals("+234", RulePrefixes.parse("00234", "PL"))
        assertEquals("+4930", RulePrefixes.parse("030", "DE"))
        assertNull(RulePrefixes.parse("abc", "PL"))
        assertNull(RulePrefixes.parse("+0", "PL"))
    }
}
