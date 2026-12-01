package sh.hnet.messages.model

import kotlinx.serialization.Serializable

/**
 * One attachment of a message being written (SPEC §5.4.6), as the app keeps it until it is sent or removed: its prepared file (a picture already scaled to the carrier's box), its type, the name it goes with.
 *
 * @param id Its own id: the file's name in the conversation's folder of attachments
 * @param size The prepared file's size in bytes; for one too large, the original's
 * @param scaled A picture made smaller (scaled or encoded again) to fit the carrier's limits
 * @param tooLarge Over what one MMS can carry, and not made smaller (a video or a file): it can't go, and nothing of it is kept but this
 * @param file The prepared file's name in the folder; empty for one too large
 */
@Serializable
data class OutgoingAttachment(
    val id: String,
    val kind: AttachmentKind,
    val contentType: String,
    val name: String,
    val size: Long,
    val scaled: Boolean = false,
    val tooLarge: Boolean = false,
    val file: String = "",
    val width: Int = 0,
    val height: Int = 0,
)

/**
 * The carrier's MMS limits for a SIM (its configuration; the owner's Orange: 300 KB, 640 × 480, subject 40 – `:diag`).
 *
 * @param textThreshold An SMS of more parts than this goes as an MMS; 0 or less never (the carrier says nothing)
 */
data class MmsLimits(
    val maxBytes: Int = 300 * 1024,
    val maxWidth: Int = 640,
    val maxHeight: Int = 480,
    val subjectMax: Int = 40,
    val textThreshold: Int = -1,
) {
    /** What the attachments of one MMS may take: the limit less room for its headers, addresses, layout and text parts. */
    val budget: Long get() = (maxBytes - OVERHEAD).toLong().coerceAtLeast(1)

    companion object {
        /** Room kept in each MMS for what isn't an attachment (headers, the SMIL layout, a part's own headers). */
        const val OVERHEAD = 8 * 1024
    }
}

/**
 * How large an MMS's pictures are made (Settings › MMS › Picture size, owner, 1 Dec 2026: MMS are mostly free now, so as good as the user's choice allows): the box a picture is scaled into, in its own orientation; within it the best that fits the carrier's size limit at JPEG 95.
 */
enum class PictureSize(private val long: Int, private val short: Int) {
    /** As large as the size limit takes at good quality, up to 1600 × 1200 (or the carrier's box, when larger). The default. */
    BEST(1600, 1200),
    LARGE(1024, 768),
    MEDIUM(800, 600),

    /** The carrier's box (Orange: 640 × 480), for older phones: what AOSP Messaging sends. */
    COMPATIBLE(0, 0);

    /** The box for [limits]' carrier: long side first. */
    fun box(limits: MmsLimits): Pair<Int, Int> {
        val carrierLong = maxOf(limits.maxWidth, limits.maxHeight)
        val carrierShort = minOf(limits.maxWidth, limits.maxHeight)
        return when (this) {
            COMPATIBLE -> carrierLong to carrierShort
            BEST -> maxOf(long, carrierLong) to maxOf(short, carrierShort)
            else -> long to short
        }
    }
}

/** Sending with attachments (LOGIKA §8): pictures scaled to the carrier's box, several MMS when they don't fit in one. No Android, tested on the JVM. */
object MmsPacking {
    /**
     * The size a picture of [width] × [height] is scaled to: within the carrier's box turned to the picture's own orientation (640 × 480 takes a portrait photo as 480 × 640), never enlarged.
     */
    fun pictureSize(width: Int, height: Int, limits: MmsLimits): Pair<Int, Int> = pictureSize(width, height, PictureSize.COMPATIBLE.box(limits))

    /** The same within a box of [box] (long side first), as [PictureSize.box] gives it. */
    fun pictureSize(width: Int, height: Int, box: Pair<Int, Int>): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        val (long, short) = box
        val (boxW, boxH) = if (width >= height) long to short else short to long
        val scale = minOf(1.0, boxW.toDouble() / width, boxH.toDouble() / height)
        return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
    }

    /**
     * The attachments of [sizes] grouped into MMS in their order (SPEC §5.4.6: split by itself, the text with the first): each group within [budget], [first] – the text's and subject's bytes – counted in the first. One too large alone goes alone (the caller refuses it before). Empty sizes: one MMS with the text alone.
     */
    fun pack(sizes: List<Long>, first: Long, budget: Long): List<List<Int>> {
        if (sizes.isEmpty()) return listOf(emptyList())
        // The text and the subject don't fit beside the first attachment: they go on their own first (review: one MMS over the carrier's limit)
        if (first > 0 && first + sizes[0] > budget) return listOf(emptyList<Int>()) + pack(sizes, 0, budget)
        val groups = ArrayList<MutableList<Int>>()
        var current = ArrayList<Int>()
        var used = first
        sizes.forEachIndexed { index, size ->
            if (current.isNotEmpty() && used + size > budget) {
                groups += current
                current = ArrayList()
                used = 0
            }
            current += index
            used += size
        }
        groups += current
        return groups
    }

    /**
     * The part counter's ring for an MMS (owner, 1 Dec 2026: as for SMS): how full the last MMS of [pack] is against [budget], shown from [SmsCounting.SHOW_FROM_PERCENT] of the first one on, and always from two MMS (their number then on Send's "MMS (2)" badge). Bytes stand for characters: [Counter.usedInPart] is the last MMS's, [Counter.used] all of them, [first] counted where it goes (the first MMS, also when it goes there alone).
     */
    fun counter(sizes: List<Long>, first: Long, budget: Long): Counter? {
        val groups = pack(sizes, first, budget)
        val inLast = groups.last().sumOf { sizes[it] } + if (groups.size == 1) first else 0
        if (groups.size == 1 && inLast * 100 < budget * SmsCounting.SHOW_FROM_PERCENT) return null
        val total = sizes.sum() + first
        return Counter(groups.size, total.toIntBytes(), (budget * groups.size).toIntBytes(), inLast.coerceAtMost(budget).toIntBytes(), budget.toIntBytes(), withoutPolish = false)
    }

    private fun Long.toIntBytes(): Int = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    /** A picture's JPEG quality (owner, 1 Dec 2026: as an iPhone's, whose 800 × 600 take about 190 KB and look good): it is made smaller rather than worse. */
    const val QUALITY = 95

    /** How much smaller a picture is made each time it doesn't fit at [QUALITY]. */
    const val SHRINK = 0.9

    /** Attachments at most in one message (SPEC §5.4.6). */
    const val MAX_ATTACHMENTS = 10
}
