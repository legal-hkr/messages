package sh.hnet.messages.model

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumbersTest {
    @Test
    fun foreignNumbersAreNamedByTheirCountry() {
        assertTrue(PhoneNumbers.isForeign("+4930123456", "PL"))
        assertFalse(PhoneNumbers.isForeign("+48601234567", "PL"))
        assertFalse(PhoneNumbers.isForeign("601234567", "PL"))
        assertEquals("Niemcy", PhoneNumbers.countryName("+4930123456", "PL", Locale.forLanguageTag("pl")))
    }

    @Test
    fun avatarLettersAsContacts() {
        assertEquals("AN", Avatars.initials("Anna", "Nowak", Locale.ROOT))
        assertEquals("Ł", Avatars.initials("Łucja", null, Locale.ROOT))
        assertEquals(null, Avatars.initials("1", null, Locale.ROOT))
        assertEquals("#", Avatars.initial("+48", Locale.ROOT))
    }
}
