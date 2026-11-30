package sh.hnet.messages.model

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** The viewer's video player rules as numbers (Gallery's `Playback`). */
object Playback {
    /** Videos up to this length loop; longer ones stop on their last frame. */
    const val LOOP_MAX_MS = 10_000L

    /** The speeds offered, 1× the default. */
    val SPEEDS = listOf(0.25f, 0.5f, 1f, 1.5f, 2f)

    /** The chrome hides this long after the last touch while a video plays (Gallery's 4 s, as the family's short snackbar; SPEC §5.7 said 3 s). */
    const val CHROME_HIDE_MS = 4_000L

    fun loops(durationMs: Long): Boolean = durationMs in 1..LOOP_MAX_MS

    /** One frame's length in milliseconds; 24 frames a second when the file doesn't say. */
    fun frameMs(frameRate: Float?): Long {
        val rate = frameRate?.takeIf { it in 1f..1000f } ?: 24f
        return (1000f / rate).toLong().coerceAtLeast(1)
    }

    /** A speed as the chip and the menu write it: "0,25", "1", "1,5" in Polish. */
    fun speedText(speed: Float, locale: Locale): String = DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale)).format(speed)

    /** A time on the player: "0:04", "1:02:03". */
    fun timeText(ms: Long): String {
        val total = (ms.coerceAtLeast(0) + 500) / 1000
        val hours = total / 3600
        val minutes = total % 3600 / 60
        val seconds = total % 60
        return if (hours > 0) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds) else "%d:%02d".format(Locale.ROOT, minutes, seconds)
    }
}
