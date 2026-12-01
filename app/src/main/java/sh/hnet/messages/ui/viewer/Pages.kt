@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.widget.ImageView
import androidx.annotation.OptIn as AndroidOptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.state.rememberPresentationState
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import sh.hnet.messages.R
import sh.hnet.messages.model.MediaPage

/** A picture decoded for the viewer. */
sealed interface Picture {
    /** A still picture at the screen's size; [full] its own size; [hdr] with its gain map (an Ultra HDR photo – an MMS keeps it, Gallery's viewer shows it so). */
    class Still(val image: ImageBitmap, val full: IntSize, val hdr: Boolean = false) : Picture

    /** A GIF or animated WebP, looping. */
    class Animated(val drawable: AnimatedImageDrawable, val full: IntSize) : Picture

    /** Not a picture the phone can read. */
    data object Broken : Picture
}

/** The viewer's pictures (Gallery's screen decode): decoded at the screen's long side at most, kept for the last few pages. */
object ViewerPictures {
    private val stills = LruCache<String, Picture.Still>(6)

    fun peek(partId: Long, longSide: Int): Picture.Still? = stills.get("$partId@$longSide")

    /**
     * An animation's first frame at about [longSide] pixels, for its flights out of the bubble and back (owner, 1 Dec 2026: GIFs fly as pictures do; Gallery flies them as their tile's still); kept apart from the pages' pictures, so a page still gets the animation. Null when it can't be read.
     */
    suspend fun firstFrame(context: Context, partId: Long, longSide: Int): ImageBitmap? {
        val key = "$partId@$longSide#first"
        stills.get(key)?.let { return it.image }
        return withContext(Dispatchers.IO) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, "content://mms/part/$partId".toUri())
                var full = IntSize.Zero
                val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    full = IntSize(info.size.width, info.size.height)
                    val longer = maxOf(info.size.width, info.size.height)
                    if (longer > longSide) {
                        val scale = longSide.toFloat() / longer
                        decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
                    }
                }
                bitmap.asImageBitmap().also { stills.put(key, Picture.Still(it, full)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
    }

    /** GIFs and WebPs may move: decoded as a drawable, which says whether they do. */
    fun mayAnimate(contentType: String): Boolean = contentType.lowercase() in MAYBE_ANIMATED

    /** The picture of [partId] at about [longSide] pixels on its longer side (never above its own size); an animation as such; or [Picture.Broken]. */
    suspend fun screen(context: Context, partId: Long, contentType: String, longSide: Int): Picture {
        peek(partId, longSide)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, "content://mms/part/$partId".toUri())
                var full = IntSize.Zero
                val header = ImageDecoder.OnHeaderDecodedListener { decoder, info, _ ->
                    full = IntSize(info.size.width, info.size.height)
                    val longer = maxOf(info.size.width, info.size.height)
                    if (longer > longSide) {
                        val scale = longSide.toFloat() / longer
                        decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
                    }
                    // The default allocator gives a hardware bitmap, uploaded here on the decoding thread, not by the render thread while the pages move
                }
                // A WebP that doesn't move comes back as a plain bitmap from the same decode, not decoded a second time
                val bitmap = if (mayAnimate(contentType)) {
                    when (val drawable = ImageDecoder.decodeDrawable(source, header)) {
                        is AnimatedImageDrawable -> {
                            drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                            return@withContext Picture.Animated(drawable, full)
                        }
                        is BitmapDrawable -> drawable.bitmap
                        else -> ImageDecoder.decodeBitmap(source, header)
                    }
                } else {
                    ImageDecoder.decodeBitmap(source, header)
                }
                // The header's size is the stored one; the decoder turns the picture upright, so its own size follows the bitmap's shape
                val upright = if ((bitmap.width > bitmap.height) == (full.width > full.height)) full else IntSize(full.height, full.width)
                Picture.Still(bitmap.asImageBitmap(), upright, bitmap.hasGainmap()).also { stills.put("$partId@$longSide", it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Gone, damaged, a format the phone can't read, or too large
                Picture.Broken
            }
        }
    }

    private val MAYBE_ANIMATED = setOf("image/gif", "image/webp")
}

/**
 * The videos' first frames for the viewer, apart from the bubbles' small ones: at the video's own size, or the screen's when the video is larger – asked for the screen's size, the platform enlarged a 176 × 144 MMS video to megabytes and pushed the bubbles' frames out of their cache (review).
 */
object ViewerFrames {
    private val cache = object : LruCache<Long, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.allocationByteCount
    }

    fun peek(partId: Long, screen: IntSize): Bitmap? = cache.get(partId)?.takeIf { screen != IntSize.Zero }

    suspend fun load(context: Context, partId: Long, screen: IntSize): Bitmap? {
        cache.get(partId)?.let { return it }
        if (screen == IntSize.Zero) return null
        val bitmap = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, "content://mms/part/$partId".toUri())
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: screen.width
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: screen.height
                val turned = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0) % 180 != 0
                val (upWidth, upHeight) = if (turned) height to width else width to height
                // Never larger than the video itself or the screen; the page fits it when drawing
                val scale = minOf(1f, screen.width.toFloat() / upWidth.coerceAtLeast(1), screen.height.toFloat() / upHeight.coerceAtLeast(1))
                retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, (upWidth * scale).roundToInt().coerceAtLeast(1), (upHeight * scale).roundToInt().coerceAtLeast(1))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        } ?: return null
        cache.put(partId, bitmap)
        return bitmap
    }
}

/** The window's longer side in pixels: what the viewer decodes for. */
@Composable
internal fun screenLongSide(): Int {
    val window = LocalWindowInfo.current.containerSize
    return maxOf(window.width, window.height, 1)
}

/**
 * One picture in the viewer (Gallery's photo page without its tiles: an MMS picture is small, carriers keep them to about 640 × 480): decoded for the screen, zoomed by pinch and double tap; a loading indicator only after a second; a picture that can't be read shows the family's problem card.
 *
 * @param onLoaded The picture is drawn (the flight in hands over to it), with the still for the flight back (an animation's first frame)
 * @param playing An animation moves: the page shown, the viewer revealed
 * @param onHdr Whether the picture drawn is an HDR one (its gain map), for the window's color mode
 */
@Composable
fun PhotoPage(page: MediaPage, onTap: () -> Unit, onLoaded: (ImageBitmap?) -> Unit, onOpenWith: () -> Unit, zoomKey: Any, pager: PagerHandoff?, playing: Boolean = true, onHdr: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val longSide = screenLongSide()
    val picture by produceState<Picture?>(ViewerPictures.peek(page.partId, longSide), page.partId, longSide) {
        value = ViewerPictures.screen(context, page.partId, page.contentType, longSide)
    }
    val loadedNow by rememberUpdatedState(onLoaded)
    val hdrNow by rememberUpdatedState(onHdr)
    LaunchedEffect(picture) {
        when (val shown = picture) {
            is Picture.Still -> {
                hdrNow(shown.hdr)
                loadedNow(shown.image)
            }
            // An animation flies back as its first frame, as it came
            is Picture.Animated -> loadedNow(ViewerPictures.firstFrame(context, page.partId, longSide))
            Picture.Broken -> {
                hdrNow(false)
                loadedNow(null)
            }
            null -> {}
        }
    }
    val current = picture
    if (current is Picture.Broken) {
        BrokenFile(onOpenWith)
        return
    }
    val full = when (current) {
        is Picture.Still -> current.full
        is Picture.Animated -> current.full
        else -> IntSize.Zero
    }
    val zoom = rememberZoomState(full, onSingleTap = onTap, pager = pager)
    LaunchedEffect(zoomKey) { zoom.reset() }

    // The loading indicator only when the decode takes over a second
    var slow by remember(page.partId) { mutableStateOf(false) }
    LaunchedEffect(page.partId, current == null) {
        if (current == null) {
            delay(1000)
            slow = true
        } else {
            slow = false
        }
    }
    val fade by animateFloatAsState(if (current != null) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "picture")

    Box(Modifier.fillMaxSize().clipToBounds()) {
        Box(Modifier.fillMaxSize().zoomable(zoom), contentAlignment = Alignment.Center) {
            when (current) {
                is Picture.Still -> Image(current.image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = fade })
                is Picture.Animated -> AndroidView(
                    factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                    // Moving only on the page shown once the viewer is revealed: under the flight it stays at the first frame the still flew as (review: a jump to another frame on landing), and pages beside it wait
                    update = { view ->
                        view.setImageDrawable(current.drawable)
                        if (playing) current.drawable.start() else current.drawable.stop()
                    },
                    onRelease = { current.drawable.stop() },
                    modifier = Modifier.fillMaxSize(),
                )
                else -> {}
            }
        }
        if (slow && current == null) LoadingIndicator(Modifier.align(Alignment.Center))
    }
}

/**
 * A video's page (Gallery's): its first frame, fitted; while it is the page shown and nothing moves the viewer, the shared player's surface over it. The frame covers the surface until the first picture is drawn, and during the swipe down and the flight. Videos don't zoom; a tap toggles the chrome.
 *
 * @param live The player's picture is wanted here now
 */
@AndroidOptIn(UnstableApi::class)
@Composable
fun VideoPage(page: MediaPage, player: ViewerPlayer, live: Boolean, onTap: () -> Unit, onOpenWith: () -> Unit) {
    val context = LocalContext.current
    val state by player.state.collectAsStateWithLifecycle()
    // A video the phone can't play (no decoder for it, a damaged file): the problem card, as a picture's
    if (state.part == page.partId && state.error) {
        BrokenFile(onOpenWith)
        return
    }
    val screen = LocalWindowInfo.current.containerSize
    val frame by produceState(ViewerFrames.peek(page.partId, screen), page.partId, screen) { value = ViewerFrames.load(context, page.partId, screen) }
    val still = remember(frame) { frame?.asImageBitmap() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }, contentAlignment = Alignment.Center) {
        still?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        if (live) {
            val presentation = rememberPresentationState(player.player)
            val size = presentation.videoSizeDp
            val fitted = if (size != null && size.isSpecified && size.width > 0f && size.height > 0f) Modifier.aspectRatio(size.width / size.height) else Modifier.fillMaxSize()
            PlayerSurface(player.player, fitted, SURFACE_TYPE_SURFACE_VIEW)
            if (presentation.coverSurface) still?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
    }
}

/** The family's problem card (Gallery's): the file can't be shown; Open with hands it to another app. Videos that can't be played too. */
@Composable
internal fun BrokenFile(onOpenWith: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ic_broken_image), contentDescription = null)
                    Text(stringResource(R.string.error_cannot_display), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
                TextButton(onClick = onOpenWith, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.menu_open_with), color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
    }
}
