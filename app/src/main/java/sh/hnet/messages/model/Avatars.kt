package sh.hnet.messages.model

import java.text.BreakIterator
import java.util.Locale

/**
 * A contact's letter avatar, copied from Dialer (model/ContactList.kt's `Avatars`, itself Contacts')
 * and kept in step with it: the same person has the same letters and color in all three apps.
 */
object Avatars {
    /** What a name that doesn't begin with a letter files under, and shows on its avatar. */
    const val OTHER = "#"

    /** The three theme container pairs a letter avatar takes its fill from. */
    const val TONES = 3

    /** The colors of the palette in many colors (Calendar's, without Graphite). */
    const val PALETTE = 11

    /** The first character as a reader sees it (a letter with its marks), upper case; [OTHER] for a digit or a sign. */
    fun initial(name: String, locale: Locale): String {
        val text = name.trim()
        if (text.isEmpty() || !text[0].isLetter()) return OTHER
        val characters = BreakIterator.getCharacterInstance(locale).apply { setText(text) }
        val end = characters.next().takeIf { it != BreakIterator.DONE } ?: text.length
        return text.substring(0, end).uppercase(locale)
    }

    /** Which of the [TONES] a contact's avatar takes: by its lookup key, so it stays after a sync and between launches. */
    fun tone(lookupKey: String): Int = Math.floorMod(lookupKey.hashCode(), TONES)

    /** Which of the [PALETTE]'s colors a contact's avatar takes, by its lookup key as [tone]. */
    fun color(lookupKey: String): Int = Math.floorMod(lookupKey.hashCode(), PALETTE)

    /**
     * The letter avatar's letters: the first of the given name and the first of the family name,
     * always in that order; one when only one of them begins with a letter; null when neither does
     * (a nickname or a company alone: the name's first letter then).
     */
    fun initials(given: String?, family: String?, locale: Locale): String? {
        val letters = listOfNotNull(given, family).map { initial(it, locale) }.filter { it != OTHER }
        return letters.joinToString("").ifEmpty { null }
    }
}
