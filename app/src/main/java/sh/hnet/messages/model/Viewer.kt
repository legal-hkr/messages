package sh.hnet.messages.model

import kotlin.math.max
import kotlin.math.min

/**
 * One page of the attachment viewer (SPEC §5.7): a picture or a video of an MMS.
 *
 * @param partId The part's row in `content://mms/part`, which also serves its data
 * @param messageKey The message's key in the conversation ("mms:7")
 * @param date When the message was received or written, in milliseconds
 * @param own Sent from this phone
 * @param sender A received group MMS's sender; null for one's own and in one-to-one conversations
 * @param name The file name the sender gave, if any
 */
data class MediaPage(
    val partId: Long,
    val messageId: Long,
    val messageKey: String,
    val date: Long,
    val own: Boolean,
    val sender: String?,
    val contentType: String,
    val video: Boolean,
    val name: String? = null,
) {
    /** The page as the bubble's attachment (opening, sharing and saving go through the same copies). */
    val attachment: Attachment get() = Attachment(partId, contentType, if (video) AttachmentKind.VIDEO else AttachmentKind.PHOTO, name)
}

/** The viewer's pages as the conversation changes under it (Gallery's `ViewerList`). */
object ViewerPages {
    /**
     * The page to show after the pages changed from [before] to [after] while [current] was shown: itself while it is there, else the next one that stayed (the one after it in the old order), else the nearest before it; null when nothing is left.
     */
    fun follow(current: Long, before: List<Long>, after: List<Long>): Long? {
        if (after.isEmpty()) return null
        if (current in after) return current
        val kept = after.toHashSet()
        val at = before.indexOf(current)
        if (at < 0) return after.first()
        before.drop(at + 1).firstOrNull { it in kept }?.let { return it }
        return before.take(at).lastOrNull { it in kept } ?: after.first()
    }
}

/** A size in pixels, as floats (pure Kotlin: the model has no Android or Compose types). */
data class Dim(val width: Float, val height: Float) {
    val empty: Boolean get() = width <= 0f || height <= 0f
}

/** A point or a shift in pixels. */
data class Vec(val x: Float, val y: Float) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y)
    operator fun minus(o: Vec) = Vec(x - o.x, y - o.y)
    operator fun times(f: Float) = Vec(x * f, y * f)

    companion object {
        val ZERO = Vec(0f, 0f)
    }
}

/**
 * The viewer's zoom as numbers (Gallery's `ZoomMath`): the image is drawn fitted and centred in the container, then scaled by `scale` about the container's centre and moved by `offset`. Scale 1 is fitted; the image never leaves the screen.
 */
object ZoomMath {
    /** Screen pixels per image pixel when fitted. */
    fun fitScale(container: Dim, image: Dim): Float =
        if (container.empty || image.empty) 0f else min(container.width / image.width, container.height / image.height)

    fun fitted(container: Dim, image: Dim): Dim {
        val fit = fitScale(container, image)
        return Dim(image.width * fit, image.height * fit)
    }

    /** The largest scale: 10 × fitted (as Gallery), further when that doesn't yet reach one image pixel per screen pixel. */
    fun maxScale(container: Dim, image: Dim): Float {
        val fit = fitScale(container, image)
        return if (fit <= 0f) MIN_MAX_SCALE else max(1f / fit, MIN_MAX_SCALE)
    }

    /** The double tap's scale (as Gallery): the image fills the screen; an image of the screen's own shape, which fills it fitted already, gets [DOUBLE_TAP_SCALE]. */
    fun fillScale(container: Dim, image: Dim): Float {
        val fitted = fitted(container, image)
        if (fitted.empty) return 1f
        val fill = max(container.width / fitted.width, container.height / fitted.height)
        return (if (fill < 1.1f) DOUBLE_TAP_SCALE else fill).coerceAtMost(maxScale(container, image))
    }

    /** The offset kept so the image stays on screen: it moves only as far as it is larger than the container. */
    fun constrain(offset: Vec, scale: Float, container: Dim, image: Dim): Vec {
        val fitted = fitted(container, image)
        if (fitted.empty) return Vec.ZERO
        val excessX = max(fitted.width * scale - container.width, 0f) / 2f
        val excessY = max(fitted.height * scale - container.height, 0f) / 2f
        return Vec(offset.x.coerceIn(-excessX, excessX), offset.y.coerceIn(-excessY, excessY))
    }

    /** The offset that keeps the image point under [focus] (container coordinates) in place when the scale goes from [scale] to [newScale]. */
    fun offsetFor(offset: Vec, scale: Float, newScale: Float, focus: Vec, container: Dim): Vec {
        val change = newScale / scale
        val fromCenter = focus - Vec(container.width / 2f, container.height / 2f)
        return offset * change + fromCenter * (1f - change)
    }

    /** Whether the zoomed image's edge is reached in the direction of a sideways drag ([dx] > 0: to the right, showing its left part): the rest of that drag moves the pages. */
    fun atEdge(offset: Vec, scale: Float, container: Dim, image: Dim, dx: Float): Boolean {
        val fitted = fitted(container, image)
        val excessX = max(fitted.width * scale - container.width, 0f) / 2f
        if (excessX <= 0f) return true
        return if (dx > 0f) offset.x >= excessX - 0.5f else offset.x <= -excessX + 0.5f
    }

    const val MIN_MAX_SCALE = 10f
    const val DOUBLE_TAP_SCALE = 2f
}
