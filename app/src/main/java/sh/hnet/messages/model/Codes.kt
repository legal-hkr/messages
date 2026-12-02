package sh.hnet.messages.model

/**
 * One-time codes (SPEC §5.14, LOGIKA §12), recognized offline: a message with a keyword – code, kod, hasło, password, PIN, BLIK, OTP, verify/weryfikacja, autoryzacja – and exactly one group of 4 to 8 digits (spaces allowed inside: "482 913"; or "123-456") that isn't part of a phone number, an amount, a date, a time, a card or account fragment ("*1234", "...7890"), an order number or a year. The code is the group's digits. Pure, tested on the JVM.
 */
object Codes {
    /**
     * A keyword at a word's start: "kodem", "PIN-u", "weryfikacyjny", "zweryfikuj"; not "kodeks", "kodowanie", "kod rabatowy / pocztowy / klienta / promocyjny", "pinezka", "pink" (review: their numbers aren't one-time codes).
     */
    private val KEYWORD = Regex(
        "(?<![\\p{L}\\d])(?:code|kod(?!eks|ow|\\s+(?:rabat|promo|poczt|klient))|hasło|haslo|password|passcode|pin(?:u|em|ie)?(?!\\p{L})|blik|otp|verif|weryfik|zweryfik|autoryzac)",
        RegexOption.IGNORE_CASE,
    )

    /** Spaces a code may have inside: a space, a no-break space, a narrow one. */
    private const val SPACE = "[ \\u00A0\\u202F]"

    /**
     * A run of 4 to 8 digits with single spaces inside, or three and three with a "-", standing alone: no letter, digit, "/", ")", "*", "•", "…" or "." right before, nor a digit or ")" with "," ":" "-" or a space between ("89,99", "14:30", "602 345 118", "(22) 555 12 34", "*1234", "...7890"); no letter, digit, "/" or "-" after, nor "." "," ":" with a digit ("28.12.2026"); a sentence's "." or "," after it is fine; no currency or "%" after.
     */
    private val GROUP = Regex(
        "(?<![\\p{L}\\d+#/)*•….]|[\\d)][,: \\u00A0\\u202F\\-])([0-9]{3}-[0-9]{3}|[0-9](?:$SPACE?[0-9]){3,7})(?![\\p{L}\\d/\\-]|[.,:]$SPACE?\\d|$SPACE\\d)(?!\\s*(?:(?:zł|zl|pln|gr|eur|usd)(?!\\p{L})|[€$%]))",
        RegexOption.IGNORE_CASE,
    )

    /** A currency right before a number: an amount ("PLN 1234", "€ 1500"). */
    private val CURRENCY_BEFORE = Regex("(?:(?<!\\p{L})(?:zł|zl|pln|eur|usd)|[€$])\\s*$", RegexOption.IGNORE_CASE)

    /** An order or reference number right before ("nr 482913", "numer", "zamówienia", "#"). */
    private val NUMBER_BEFORE = Regex("(?:(?<!\\p{L})(?:nr|no|numer|number|zamówieni\\p{L}*|order)\\.?|#)\\s*$", RegexOption.IGNORE_CASE)

    /** A year: 19xx or 20xx with "r." / "roku" / "year" after, or a month, "w" or "in" before, or alone at the end after a word. */
    private val YEAR_AFTER = Regex("^\\s*(?:r\\.|roku|rok(?!\\p{L})|year)", RegexOption.IGNORE_CASE)
    private val YEAR_BEFORE = Regex("(?:(?<!\\p{L})(?:w|in|of|stycznia|lutego|marca|kwietnia|maja|czerwca|lipca|sierpnia|września|października|listopada|grudnia|january|february|march|april|may|june|july|august|september|october|november|december))\\s*$", RegexOption.IGNORE_CASE)

    /** The code in [text] and where it stands, or null when the text has no keyword or not exactly one candidate group. */
    fun find(text: String): Found? {
        if (!KEYWORD.containsMatchIn(text)) return null
        val candidates = GROUP.findAll(text).filter { match ->
            val before = text.substring(0, match.range.first)
            !CURRENCY_BEFORE.containsMatchIn(before) && !NUMBER_BEFORE.containsMatchIn(before) && !year(match.value, before, text.substring(match.range.last + 1))
        }.toList()
        // Beside another candidate a year-like group ("… do 31 grudnia 2026") gives way; alone it may be the code ("Kod 2019")
        val others = candidates.filterNot { yearLike(it.value) }
        val group = (if (candidates.size > 1 && others.size == 1) others else candidates).singleOrNull() ?: return null
        // Its digits as plain 0–9 (another script's digits wouldn't go into a number field; review)
        val digits = group.value.filter { it.isDigit() }.map { Character.forDigit(Character.digit(it, 10), 10) }.joinToString("")
        return Found(digits, group.range)
    }

    private fun yearLike(value: String): Boolean {
        val digits = value.filter { it.isDigit() }
        return digits.length == 4 && (digits.startsWith("19") || digits.startsWith("20")) && value.all { it.isDigit() }
    }

    private fun year(value: String, before: String, after: String): Boolean =
        yearLike(value) && (YEAR_AFTER.containsMatchIn(after) || YEAR_BEFORE.containsMatchIn(before))

    /** A code, and where it stands in the text (for masking). */
    data class Found(val code: String, val range: IntRange)

    /** [text] with its code masked (SPEC §5.14: the list's snippet), or as it is without one. */
    fun masked(text: String): String {
        val found = find(text) ?: return text
        return text.replaceRange(found.range, MASK)
    }

    const val MASK = "••••••"
}
