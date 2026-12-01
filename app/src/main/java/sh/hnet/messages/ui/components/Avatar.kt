package sh.hnet.messages.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.util.Size
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Avatars

/** Photos already read, by address and size in pixels; small enough to keep a screenful and some scrolling. Copied from Dialer. */
private object Photos {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun peek(address: String, px: Int): ImageBitmap? = cache.get("$address@$px")?.asImageBitmap()

    suspend fun load(context: Context, address: String, px: Int): ImageBitmap? {
        val key = "$address@$px"
        cache.get(key)?.let { return it.asImageBitmap() }
        val bitmap = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.loadThumbnail(address.toUri(), Size(px, px), null)
            } catch (_: Exception) {
                // Gone meanwhile (a sync), or not readable: the letter avatar stands in
                null
            }
        } ?: return null
        cache.put(key, bitmap)
        return bitmap.asImageBitmap()
    }
}

/** The contacts storage's thumbnail size (`DisplayPhoto.THUMBNAIL_MAX_DIM`, 96 px in AOSP): a photo shown larger is read from the full one. */
private const val THUMBNAIL_PX = 96

/** Whether letter avatars take the palette in many colors (Settings › Display, as Contacts and Dialer); provided by the shell. */
val LocalAvatarColors = staticCompositionLocalOf { true }

/** Calendar's palette without Graphite (fill, the color on it), in [Avatars.color]'s order; the notifications take it too. */
val AVATAR_PALETTE = listOf(
    R.color.avatar_red_fill to R.color.avatar_red_on, R.color.avatar_orange_fill to R.color.avatar_orange_on,
    R.color.avatar_amber_fill to R.color.avatar_amber_on, R.color.avatar_olive_fill to R.color.avatar_olive_on,
    R.color.avatar_green_fill to R.color.avatar_green_on, R.color.avatar_teal_fill to R.color.avatar_teal_on,
    R.color.avatar_sky_fill to R.color.avatar_sky_on, R.color.avatar_blue_fill to R.color.avatar_blue_on,
    R.color.avatar_violet_fill to R.color.avatar_violet_on, R.color.avatar_magenta_fill to R.color.avatar_magenta_on,
    R.color.avatar_raspberry_fill to R.color.avatar_raspberry_on,
)

/**
 * A contact's avatar, copied from Dialer (itself Contacts') and kept in step with it, so a person looks the same in the three apps: the photo cropped to a circle, or the letters on a color chosen by the lookup key – one of Calendar's palette, or of the theme's three container roles when Settings › Display says so.
 */
@Composable
fun ContactAvatar(person: Person, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    // The storage's thumbnail is at most THUMBNAIL_PX square: a larger avatar reads the full photo
    val source = if (person.largePhoto != null && px > THUMBNAIL_PX) person.largePhoto else person.photo
    val image by produceState(source?.let { Photos.peek(it, px) }, source, px) {
        value = source?.let { Photos.load(context, it, px) } ?: person.photo?.takeIf { it != source }?.let { Photos.load(context, it, px) }
    }
    val bitmap = image
    if (bitmap != null) {
        Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.size(size).clip(CircleShape))
        return
    }
    val colors = MaterialTheme.colorScheme
    val (fill, text) = if (LocalAvatarColors.current) {
        AVATAR_PALETTE[Avatars.color(person.lookupKey)].let { (f, t) -> colorResource(f) to colorResource(t) }
    } else {
        when (Avatars.tone(person.lookupKey)) {
            0 -> colors.primaryContainer to colors.onPrimaryContainer
            1 -> colors.secondaryContainer to colors.onSecondaryContainer
            else -> colors.tertiaryContainer to colors.onTertiaryContainer
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    val letters = person.initials ?: Avatars.initial(person.name, locale)
    val style = MaterialTheme.typography.titleMedium
    // Two letters a little smaller, so the wider pair keeps clear of the circle's edge
    val fontSize = with(LocalDensity.current) { (size * if (letters.length > 1) 0.36f else 0.42f).toSp() }
    Box(modifier.size(size).background(fill, CircleShape), contentAlignment = Alignment.Center) {
        Text(letters, style = style.copy(fontSize = fontSize, lineHeight = fontSize), color = text, maxLines = 1)
    }
}

/**
 * The avatar of one address (SPEC §5.1): its contact's, else a sign of what it is – `person` for a number, `tag` for a short code (both on `secondaryContainer`), `apartment` on `tertiaryContainer` for a sender name, which can't be answered.
 */
@Composable
fun AddressAvatar(address: String, person: Person?, size: Dp, modifier: Modifier = Modifier) {
    if (person != null) {
        ContactAvatar(person, size, modifier)
        return
    }
    val colors = MaterialTheme.colorScheme
    when (Addresses.kind(address)) {
        AddressKind.NAME -> SignAvatar(R.drawable.ic_apartment, colors.tertiaryContainer, colors.onTertiaryContainer, size, modifier)
        AddressKind.SHORT_CODE -> SignAvatar(R.drawable.ic_tag, colors.secondaryContainer, colors.onSecondaryContainer, size, modifier)
        else -> SignAvatar(R.drawable.ic_person, colors.secondaryContainer, colors.onSecondaryContainer, size, modifier)
    }
}

@Composable
private fun SignAvatar(@DrawableRes icon: Int, fill: Color, tint: Color, size: Dp, modifier: Modifier) {
    Box(modifier.size(size).background(fill, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * A conversation's avatar: its one participant's, or for a group the first two members' at two thirds of the size, top-start and bottom-end; the bottom-end one over the other, which has a 2 dp gap cut out around it – the row's own background shows through, whatever it is (owner, 1 Dec 2026: SPEC §5.1's ring in the surface color showed as an outline on pinned and selected rows, unlike the rest of the interface).
 *
 * @param people The participants' contacts by address (absent: none)
 */
@Composable
fun ConversationAvatar(addresses: List<String>, people: Map<String, Person>, size: Dp, modifier: Modifier = Modifier) {
    if (addresses.size <= 1) {
        val address = addresses.firstOrNull().orEmpty()
        AddressAvatar(address, people[address], size, modifier)
        return
    }
    val small = size * 2 / 3
    Box(modifier.size(size)) {
        val (under, over) = addresses.take(2)
        AddressAvatar(
            under,
            people[under],
            small,
            Modifier.align(Alignment.TopStart)
                // Its own layer, so clearing cuts only this avatar, not what lies under it
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    // The other avatar's circle and the gap, in this one's coordinates: it stands (size − small) further right and down
                    val radius = small.toPx() / 2
                    val shift = (size - small).toPx()
                    drawCircle(Color.Black, radius = radius + GROUP_GAP.toPx(), center = Offset(shift + radius, shift + radius), blendMode = BlendMode.Clear)
                },
        )
        AddressAvatar(over, people[over], small, Modifier.align(Alignment.BottomEnd))
    }
}

/** The gap between a group's two avatars. */
private val GROUP_GAP = 2.dp
