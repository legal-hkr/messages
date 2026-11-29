package sh.hnet.messages.ui.conversation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.messages.R

/** Pictures of MMS parts already decoded, by part and width in pixels; enough for a few screens of a conversation. */
private object PartImages {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun peek(partId: Long, px: Int): ImageBitmap? = cache.get("$partId@$px")?.asImageBitmap()

    suspend fun load(context: Context, partId: Long, px: Int): ImageBitmap? {
        val key = "$partId@$px"
        cache.get(key)?.let { return it.asImageBitmap() }
        val bitmap = withContext(Dispatchers.IO) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, "content://mms/part/$partId".toUri())
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    // Decoded at the bubble's width, never larger than the picture itself
                    val width = info.size.width
                    if (width > px) decoder.setTargetSize(px, (info.size.height.toLong() * px / width).toInt().coerceAtLeast(1))
                }
            } catch (_: Exception) {
                // Gone, or not a picture the phone can read: the bubble shows the kind instead
                null
            }
        } ?: return null
        cache.put(key, bitmap)
        return bitmap.asImageBitmap()
    }
}

/**
 * An MMS picture filling its bubble (SPEC §4.1, media bubbles without the viewer until stage 2a): decoded off the main thread at the bubble's width, its own aspect ratio; a placeholder of the bubble's size while it loads or when it can't be read.
 */
@Composable
fun MmsImage(partId: Long, width: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { width.roundToPx() }
    val image by produceState(PartImages.peek(partId, px), partId, px) { value = PartImages.load(context, partId, px) }
    val bitmap = image
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height))
    } else {
        Box(modifier.fillMaxWidth().aspectRatio(4f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_photo), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
        }
    }
}
