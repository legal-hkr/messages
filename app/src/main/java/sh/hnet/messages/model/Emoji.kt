package sh.hnet.messages.model

import java.text.BreakIterator
import java.util.Locale

/** Whether a text is only one to three emoji (SPEC §4.1): such a message is shown large, without a bubble. No Android, tested on the JVM. */
object Emoji {
    const val MAX = 3

    fun onlyEmoji(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) return false
        val characters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(trimmed) }
        var count = 0
        var start = characters.first()
        var end = characters.next()
        while (end != BreakIterator.DONE) {
            val cluster = trimmed.substring(start, end)
            if (cluster.isBlank()) {
                start = end
                end = characters.next()
                continue
            }
            if (!isEmoji(cluster)) return false
            if (++count > MAX) return false
            start = end
            end = characters.next()
        }
        return count > 0
    }


    /** A user-perceived character that is an emoji: its first code point is a pictograph, a flag letter or a symbol shown as emoji (with VS16). */
    private fun isEmoji(cluster: String): Boolean {
        val first = cluster.codePointAt(0)
        return when {
            first in 0x1F000..0x1FAFF -> true
            first in 0x2600..0x27BF -> true
            first in 0x2B00..0x2BFF -> true
            first in 0x1F1E6..0x1F1FF -> true
            cluster.contains('️') && (first in 0x2000..0x3300 || first == '#'.code || first == '*'.code || first in '0'.code..'9'.code) -> true
            else -> false
        }
    }
}
