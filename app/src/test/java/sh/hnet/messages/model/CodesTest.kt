package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Made-up messages in the shapes banks, BLIK, couriers and logins use. */
class CodesTest {
    private fun code(text: String) = Codes.find(text)?.code

    @Test
    fun banksAndLogins() {
        assertEquals("482913", code("Twój kod weryfikacyjny to 482913. Nie podawaj go nikomu."))
        assertEquals("482913", code("Kod: 482 913"))
        assertEquals("7391", code("Your verification code is 7391"))
        assertEquals("55120934", code("Hasło jednorazowe nr 3: 55120934"))
        assertEquals("1234", code("PIN-u nie podawaj: 1234"))
        assertEquals("880211", code("G-880211 is your Google verification code."))
        // Card and account fragments beside the code (review)
        assertEquals("12345678", code("Kod 3D Secure: 12345678. Transakcja kartą *1234 na kwotę 123,45 PLN"))
        assertEquals("45678901", code("Rach.: ...7890. Haslo: 45678901"))
        assertEquals("48291337", code("Kod 48291337 zlecenia nr 2"))
        assertEquals("123456", code("Your WhatsApp code: 123-456"))
        assertEquals("482913", code("Use 482913 to verify your account"))
        assertEquals("482913", code("Kod: 482\u00A0913"))
        assertEquals("482913", code("Kod 482913 ważny do 31 grudnia 2026"))
    }

    @Test
    fun blikAndCouriers() {
        assertEquals("739104", code("Kod BLIK 739104 do płatności 89,99 zł. Nie podawaj go nikomu."))
        assertEquals("482913", code("Paczka czeka w automacie WAW12A przy ul. Długiej 5. Kod odbioru 482913, ważny 48 godzin."))
        assertEquals("4829", code("Kod odbioru 4829 – paczka 2026-118-77 w automacie do 28.12.2026"))
    }

    @Test
    fun notCodes() {
        // No keyword
        assertNull(code("Spotkanie o 1830 w sali 2045"))
        // Phone numbers, amounts, dates, times
        assertNull(code("Kod pocztowy? Zadzwoń 602 345 118"))
        assertNull(code("Kod rabatowy na 1500 zł"))
        assertNull(code("Kod promocji: PLN 2500"))
        assertNull(code("Kod ważny do 28.12.2026"))
        assertNull(code("Hasło do Wi-Fi zmienione o 14:30"))
        // Two groups: which one?
        assertNull(code("Kod 1234 lub 5678"))
        // A keyword only inside a word
        assertNull(code("Spinning 4521 calories"))
        // Not one-time codes (review)
        assertNull(code("Kod rabatowy WIOSNA 2026"))
        assertNull(code("Kodeks pracy 2026"))
        assertNull(code("Kod ważny w 2026 roku"))
        assertNull(code("Zamówienie nr 482913, kod odbioru wyślemy SMS-em"))
        assertNull(code("Pinezka nr 4521"))
        assertNull(code("Kod? Zadzwoń (22) 555 12 34"))
    }

    @Test
    fun masked() {
        assertEquals("Kod BLIK ${Codes.MASK} do płatności 89,99 zł.", Codes.masked("Kod BLIK 739104 do płatności 89,99 zł."))
        assertEquals("Cześć!", Codes.masked("Cześć!"))
    }
}
