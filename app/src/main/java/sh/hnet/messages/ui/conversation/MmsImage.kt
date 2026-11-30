package sh.hnet.messages.ui.conversation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.messages.R

/** Pictures of MMS parts already decoded, by part and the box they fill in pixels; enough for a few screens of a conversation. */
private object PartImages {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun peek(partId: Long, box: PictureBox): ImageBitmap? = cache.get("$partId@$box")?.asImageBitmap()

    /**
     * Decodes the picture for [box]: scaled so it just covers the box (never enlarged), then cropped to the box's centre, so a bitmap is never larger than what is shown – a picture 40,000 pixels tall from a sender costs no more than any other.
     */
    suspend fun load(context: Context, partId: Long, box: PictureBox): ImageBitmap? {
        val key = "$partId@$box"
        cache.get(key)?.let { return it.asImageBitmap() }
        val bitmap = withContext(Dispatchers.IO) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, "content://mms/part/$partId".toUri())
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val width = info.size.width.coerceAtLeast(1)
                    val height = info.size.height.coerceAtLeast(1)
                    val (boxWidth, boxHeight) = box.forPicture(width, height)
                    val scale = minOf(1f, maxOf(boxWidth.toFloat() / width, boxHeight.toFloat() / height))
                    val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
                    val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
                    decoder.setTargetSize(targetWidth, targetHeight)
                    // The largest part of the box's aspect (the whole box when the picture covers it; a smaller picture keeps its pixels)
                    val cropWidth = minOf(targetWidth, (targetHeight.toLong() * boxWidth / boxHeight).toInt()).coerceAtLeast(1)
                    val cropHeight = minOf(targetHeight, (targetWidth.toLong() * boxHeight / boxWidth).toInt()).coerceAtLeast(1)
                    val left = (targetWidth - cropWidth) / 2
                    val top = (targetHeight - cropHeight) / 2
                    decoder.crop = Rect(left, top, left + cropWidth, top + cropHeight)
                }
            } catch (_: Throwable) {
                // Gone, not a picture the phone can read, or too large: the bubble shows the kind instead
                null
            }
        } ?: return null
        cache.put(key, bitmap)
        return bitmap.asImageBitmap()
    }
}

/** The box a picture fills, in pixels: its width, and its height within [minHeight]–[maxHeight] (both [width] for a square cell). */
private data class PictureBox(val width: Int, val minHeight: Int, val maxHeight: Int) {
    /** The box for a picture of [pictureWidth] × [pictureHeight]: the bubble's width, the picture's own height within the bounds. */
    fun forPicture(pictureWidth: Int, pictureHeight: Int): Pair<Int, Int> =
        width to (width.toLong() * pictureHeight / pictureWidth).toInt().coerceIn(minHeight, maxHeight).coerceAtLeast(1)

    override fun toString() = "${width}x$minHeight-$maxHeight"
}

/**
 * An MMS picture in its bubble (SPEC board 04): decoded off the main thread for its box – [width], its own aspect ratio with the height kept within [minHeight]–[maxHeight] (cropped centre beyond), or a [square] cell of a grid; a placeholder of the same size while it loads or when it can't be read.
 */
@Composable
fun MmsImage(partId: Long, width: Dp, modifier: Modifier = Modifier, square: Boolean = false, minHeight: Dp = 0.dp, maxHeight: Dp = MAX_HEIGHT) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val box = with(density) {
        val px = width.roundToPx()
        if (square) PictureBox(px, px, px) else PictureBox(px, minHeight.roundToPx().coerceAtLeast(1), maxHeight.roundToPx().coerceAtLeast(1))
    }
    val image by produceState(PartImages.peek(partId, box), partId, box) { value = PartImages.load(context, partId, box) }
    val bitmap = image
    val height = when {
        square -> width
        bitmap != null -> with(density) { bitmap.height.toDp() * (width / bitmap.width.toDp()) }.coerceIn(minHeight, maxHeight)
        else -> (width * 0.75f).coerceIn(minHeight, maxHeight)
    }
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.size(width, height))
    } else {
        Box(modifier.size(width, height).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_photo), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
        }
    }
}

/** No picture is taller than this, whatever it asks (a bound for the decoder). */
private val MAX_HEIGHT = 2000.dp
