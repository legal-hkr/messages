package sh.hnet.messages.model

/**
 * How a text splits into SMS parts, as the platform counts it (`SmsMessage.calculateLength`): the parts, the code units used (septets in GSM 7-bit, where `€` counts two; UTF-16 units in Unicode), the units left in the last part, and whether it goes in Unicode.
 */
data class SmsLength(val parts: Int, val units: Int, val remaining: Int, val unicode: Boolean) {
    /** What the parts hold together: 160 or 70 in one part, 153 or 67 per part of several. */
    val capacity: Int get() = units + remaining
}

/** The Polish letters and their plain ones (W7): only these are replaced, every other character stays (as the diagnostics app measured). */
object PolishLetters {
    private const val POLISH = "ąćęłńóśźżĄĆĘŁŃÓŚŹŻ"
    private const val PLAIN = "acelnoszzACELNOSZZ"

    fun any(text: String): Boolean = text.any { it in POLISH }

    fun plain(text: String): String = buildString(text.length) { text.forEach { c -> append(POLISH.indexOf(c).let { if (it < 0) c else PLAIN[it] }) } }
}

/**
 * The part counter (SPEC-part-counter §4): the ring around Send fills with the current part, from 80 % of the first one on ("128/160", "56/70"); from two parts a badge says how many. [used] of [capacity] is the whole text against what its parts hold ("210/306"), for the exact count.
 *
 * @param usedInPart What the current (last) part holds of its [partCapacity]: 160 or 70 alone, 153 or 67 as one of several
 * @param withoutPolish The text goes without its Polish letters (Settings › Sending): the exact count says so first
 */
data class Counter(val parts: Int, val used: Int, val capacity: Int, val usedInPart: Int, val partCapacity: Int, val withoutPolish: Boolean) {
    /** How full the current part is, 0 to 1: the ring's sweep. */
    val fraction: Float get() = if (partCapacity <= 0) 0f else (usedInPart.toFloat() / partCapacity).coerceIn(0f, 1f)
}

/** The composer's counting (SPEC-part-counter, W7). No Android: the platform's count comes in as [length], so it is tested on the JVM. */
object SmsCounting {
    /** The ring shows from this share of the first part on (SPEC-part-counter §4.2): 128 of 160, 56 of 70. */
    const val SHOW_FROM_PERCENT = 80

    /** The text as it will go: without its Polish letters when the setting says so and the recipient isn't an emergency number (never changed, LOGIKA §6). */
    fun outgoing(text: String, withoutPolish: Boolean, emergency: Boolean): String = if (withoutPolish && !emergency) PolishLetters.plain(text) else text

    fun counter(text: String, length: SmsLength, withoutPolish: Boolean): Counter? {
        if (text.isEmpty()) return null
        val parts = length.parts.coerceAtLeast(1)
        if (parts == 1 && length.units * 100 < length.capacity * SHOW_FROM_PERCENT) return null
        val partCapacity = length.capacity / parts
        val usedInPart = (length.units - partCapacity * (parts - 1)).coerceIn(0, partCapacity)
        return Counter(parts, length.units, length.capacity, usedInPart, partCapacity, withoutPolish && PolishLetters.any(text))
    }

}
