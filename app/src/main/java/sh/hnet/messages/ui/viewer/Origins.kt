package sh.hnet.messages.ui.viewer

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize

/**
 * Where a picture or video is in its bubble on screen, so the viewer can fly it out of there on open and back into
 * it on close (Gallery's media origins; SPEC §5.7: the bubble grows into the viewer).
 *
 * @param bounds Full bounds in root coordinates, also the parts scrolled out of view
 * @param visible Whether any of it is on screen; a hidden origin gets a fade instead of a flight
 * @param corners Its corner radii in pixels as drawn, clockwise from the top left (each its own: a picture in a bubble's corner has that corner's)
 */
class MediaOrigin(val bounds: Rect, val visible: Boolean, val corners: Corners)

/** Four corner radii in pixels, clockwise from the top left (absolute, whatever the layout direction). */
data class Corners(val topLeft: Float, val topRight: Float, val bottomRight: Float, val bottomLeft: Float) {
    companion object {
        fun all(px: Float) = Corners(px, px, px, px)

        fun lerp(a: Corners, b: Corners, t: Float) = Corners(
            androidx.compose.ui.util.lerp(a.topLeft, b.topLeft, t),
            androidx.compose.ui.util.lerp(a.topRight, b.topRight, t),
            androidx.compose.ui.util.lerp(a.bottomRight, b.bottomRight, t),
            androidx.compose.ui.util.lerp(a.bottomLeft, b.bottomLeft, t),
        )
    }
}

/** The pictures on screen by their part's id (as text), and the one hidden while it is in the viewer. */
class MediaOrigins {
    // Read only when the viewer opens or closes, so a plain map: no recomposition while scrolling
    private val origins = HashMap<String, MediaOrigin>()

    /** The picture lifted into the viewer: it shows as an empty place meanwhile. */
    var hiddenKey by mutableStateOf<String?>(null)

    operator fun get(key: String): MediaOrigin? = origins[key]

    internal fun put(key: String, origin: MediaOrigin) {
        origins[key] = origin
    }

    internal fun remove(key: String) {
        origins.remove(key)
    }
}

val LocalMediaOrigins = staticCompositionLocalOf { MediaOrigins() }

/**
 * Marks this element as the picture of the part with [key] for the viewer's flight, and hides it
 * while it is in the viewer. The element must show the picture filling it.
 *
 * @param shape The element's shape, as it is clipped
 */
fun Modifier.mediaOrigin(key: String?, shape: CornerBasedShape): Modifier = if (key == null) this else composed {
    val origins = LocalMediaOrigins.current
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    DisposableEffect(origins, key) { onDispose { origins.remove(key) } }
    onGloballyPositioned { coordinates ->
        val size = coordinates.size.toSize()
        val bounds = Rect(coordinates.positionInRoot(), size)
        val start = shape.topStart.toPx(size, density)
        val end = shape.topEnd.toPx(size, density)
        val bottomEnd = shape.bottomEnd.toPx(size, density)
        val bottomStart = shape.bottomStart.toPx(size, density)
        val corners = if (rtl) Corners(end, start, bottomStart, bottomEnd) else Corners(start, end, bottomEnd, bottomStart)
        origins.put(key, MediaOrigin(bounds, !coordinates.boundsInRoot().isEmpty, corners))
    }.graphicsLayer { alpha = if (origins.hiddenKey == key) 0f else 1f }
}

/** This rect's largest centred sub-rect of [aspect] (width / height). */
internal fun Rect.fitted(aspect: Float): Rect {
    if (aspect <= 0f || width <= 0f || height <= 0f) return this
    val size = if (width / height > aspect) Size(height * aspect, height) else Size(width, width / aspect)
    return Rect(Offset(center.x - size.width / 2f, center.y - size.height / 2f), size)
}
