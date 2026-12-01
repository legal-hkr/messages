package sh.hnet.messages.model

import java.text.Normalizer
import java.util.Locale

/*
 * The recipients' search (SPEC §5.5), Dialer's and Contacts' search (their model/Search.kt) kept in
 * step: the same folding of letters, the same number matching with and without the country code.
 * Names, nicknames and phonetic names, and numbers; no e-mails, companies or notes.
 */

/**
 * One number of a contact.
 *
 * @param display The number as the user's country writes it
 * @param type The storage's type code with its [label], which the row names ("mobile")
 */
data class ContactNumber(val number: String, val display: String, val type: Int, val label: String?, val isDefault: Boolean)

/**
 * A contact with numbers, as a new conversation picks it.
 *
 * @param name The name shown (in the chosen order)
 * @param other The other names search looks in: the parts of the name, nicknames, phonetic names
 */
data class Recipient(val contactId: Long, val lookupKey: String, val name: String, val other: List<String>, val numbers: List<ContactNumber>)

/**
 * A found contact: [range] the match in its name (highlighted), or [number] the number that matched a number query, with the match at [range] in its display.
 */
data class Found(val recipient: Recipient, val range: IntRange?, val number: ContactNumber? = null)

object Search {
    /** Characters a number query may have besides digits. */
    private const val NUMBER_SIGNS = " +-()."

    /** A character without its marks, lower case: "Ł" is "l", "ś" is "s". One character in, one out, so places stay. */
    fun fold(c: Char): Char {
        // ASCII as it is, lower case; anything else worked out once and kept (review: a message search folds every character of every body)
        if (c < '\u0080') return c.lowercaseChar()
        val known = folded[c.code]
        if (known != '\u0000') return known
        val lower = c.lowercaseChar()
        val result = if (lower == 'ł') 'l' else Normalizer.normalize(lower.toString(), Normalizer.Form.NFD).firstOrNull() ?: lower
        folded[c.code] = result
        return result
    }

    /** Every character folded so far, by its code (0: not yet). */
    private val folded = CharArray(65_536)

    private fun fold(text: String): String = buildString(text.length) { text.forEach { append(fold(it)) } }

    /** A query with a diacritic is compared exactly, case aside; one without matches with or without them. */
    private fun hasMarks(query: String): Boolean = fold(query) != query.lowercase(Locale.ROOT)

    /** Whether a query reads as a number: at least one digit and nothing but digits and the signs numbers are written with. */
    fun isNumberQuery(query: String): Boolean {
        val q = query.trim()
        return q.any { it.isDigit() } && q.all { it.isDigit() || it in NUMBER_SIGNS }
    }

    /** Where [query] starts in [text] at the start of a word; null when it doesn't. */
    fun findText(text: String, query: String): IntRange? {
        val q = query.trim()
        if (q.isEmpty()) return null
        val exact = hasMarks(q)
        val haystack = if (exact) text.lowercase(Locale.ROOT) else fold(text)
        val needle = if (exact) q.lowercase(Locale.ROOT) else fold(q)
        // lowercase() may change a text's length (İ); the places then can't be trusted to highlight
        if (haystack.length != text.length) return null
        var from = 0
        while (true) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) return null
            if (at == 0 || !haystack[at - 1].isLetterOrDigit()) return at until at + needle.length
            from = at + 1
        }
    }

    /**
     * Whether a number query matches [number]: the query's digits anywhere in the number's, also with the region's country code [countryCode] (or 00 and the code) taken off the query's start, or – as Dialer – the region's trunk prefix [trunk] (the UK's and Germany's 0: "07700 900" finds "+44 7700 900123"), then only at the national number's start. Returns the matched digits of [number] as a range over its characters, for the highlight.
     */
    fun findNumber(number: String, query: String, countryCode: String?, trunk: String? = null): IntRange? {
        val queryDigits = query.filter { it.isDigit() }
        if (queryDigits.isEmpty()) return null
        val numberDigits = number.filter { it.isDigit() }
        val withoutCode = countryCode?.let { cc -> listOf("00$cc", cc).firstNotNullOfOrNull { prefix -> queryDigits.removePrefix(prefix).takeIf { it != queryDigits && it.length >= 3 } } }
        for (q in listOfNotNull(queryDigits, withoutCode)) {
            val at = numberDigits.indexOf(q)
            if (at >= 0) return digitRange(number, at, q.length)
        }
        // Without its trunk prefix the query is the national number's start: right after the number's country code ("0221" is Cologne, not any 221), or the very start of a number stored nationally without the prefix
        val withoutTrunk = trunk?.takeIf { it.isNotEmpty() }?.let { queryDigits.removePrefix(it).takeIf { rest -> rest != queryDigits && rest.length >= 3 } } ?: return null
        val international = number.trimStart().startsWith('+') || numberDigits.startsWith("00")
        val starts = listOfNotNull(
            countryCode?.let { "00$it" }?.takeIf { numberDigits.startsWith(it) }?.length,
            countryCode?.takeIf { number.trimStart().startsWith('+') && numberDigits.startsWith(it) }?.length,
            0.takeIf { !international },
        )
        return starts.firstOrNull { numberDigits.startsWith(withoutTrunk, it) }?.let { digitRange(number, it, withoutTrunk.length) }
    }

    /** The characters of [text] holding its digits from [first] for [count] digits. */
    private fun digitRange(text: String, first: Int, count: Int): IntRange? {
        var digit = 0
        var start = -1
        for ((i, c) in text.withIndex()) {
            if (!c.isDigit()) continue
            if (digit == first) start = i
            if (digit == first + count - 1) return start until i + 1
            digit++
        }
        return null
    }

    /** The contacts matching [query], in the order given: first those matched in the name shown, then in their other names. An empty query: all. */
    fun find(recipients: List<Recipient>, query: String, countryCode: String?, trunk: String? = null): List<Found> {
        val q = query.trim()
        if (q.isEmpty()) return recipients.map { Found(it, null) }
        val number = isNumberQuery(q)
        val names = ArrayList<Found>()
        val others = ArrayList<Found>()
        for (recipient in recipients) {
            if (number) {
                recipient.numbers.firstNotNullOfOrNull { n -> findNumber(n.display, q, countryCode, trunk)?.let { Found(recipient, it, n) } }?.let { names += it }
                continue
            }
            val range = findText(recipient.name, q)
            when {
                range != null -> names += Found(recipient, range)
                recipient.other.any { findText(it, q) != null } -> others += Found(recipient, null)
            }
        }
        return names + others
    }
}
