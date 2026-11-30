package sh.hnet.messages.ui.conversation

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.mms.MmsFiles
import sh.hnet.messages.model.Attachment
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.phone.Region
import sh.hnet.messages.ui.components.AddressAvatar
import sh.hnet.messages.ui.list.icon
import sh.hnet.messages.ui.list.label
import sh.hnet.messages.ui.viewer.mediaOrigin

/** A tap opens [attachment]; a long press selects the bubble, as anywhere else on it. */
private fun Modifier.opens(attachment: Attachment, actions: MmsBubbleActions): Modifier =
    combinedClickable(onClick = { actions.open(attachment) }, onLongClick = actions.longPress)

/**
 * The corners of an MMS bubble's media (owner, 1 Dec 2026: one rule for every picture and video, as the grid's): each tile its own 6 dp corners (Gallery's grid), and where it fills one of the bubble's corners, that corner's radius – the bubble's shape and the tile's then agree, and the viewer's flight starts and ends on the corners that are shown.
 *
 * @param bubble The bubble's corner radii: top start, top end, bottom end, bottom start
 * @param top The media begin at the bubble's top edge
 * @param bottom The media end at its bottom edge (nothing below them)
 */
class MediaCorners(private val bubble: List<Dp>, private val top: Boolean, private val bottom: Boolean) {
    /** A tile's shape: [first] and [last] row of the media, [start] and [end] column. */
    fun shape(first: Boolean, last: Boolean, start: Boolean, end: Boolean): RoundedCornerShape = RoundedCornerShape(
        topStart = if (top && first && start) maxOf(bubble[0], TILE_CORNER) else TILE_CORNER,
        topEnd = if (top && first && end) maxOf(bubble[1], TILE_CORNER) else TILE_CORNER,
        bottomEnd = if (bottom && last && end) maxOf(bubble[2], TILE_CORNER) else TILE_CORNER,
        bottomStart = if (bottom && last && start) maxOf(bubble[3], TILE_CORNER) else TILE_CORNER,
    )

    /** The same corners for media lower in the bubble: [top] no longer, and [bottom] only for the last. */
    fun below(last: Boolean) = MediaCorners(bubble, top = false, bottom = bottom && last)

    fun forLast(last: Boolean) = MediaCorners(bubble, top = top, bottom = bottom && last)
}

/**
 * The pictures of one MMS (SPEC board 04): one fills its bubble's 240 dp, its height 120–320 dp, cropped centre beyond; several in a 2-column grid as Gallery's (square tiles, 2 dp gaps; an odd last one across the row), the fourth saying "+N" when there are more. Corners by [corners].
 */
@Composable
fun PictureGrid(pictures: List<Attachment>, width: Dp, actions: MmsBubbleActions, corners: MediaCorners) {
    if (pictures.size == 1) {
        val picture = pictures.single()
        val shape = corners.shape(first = true, last = true, start = true, end = true)
        MmsImage(picture.id, width, Modifier.mediaOrigin(picture.id.toString(), shape).clip(shape).opens(picture, actions), minHeight = 120.dp, maxHeight = 320.dp)
        return
    }
    val cell = (width - 2.dp) / 2
    val shown = pictures.take(4)
    val more = pictures.size - 4
    val rows = shown.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.forEachIndexed { row, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                pair.forEachIndexed { column, picture ->
                    val index = row * 2 + column
                    val shape = corners.shape(first = row == 0, last = row == rows.lastIndex, start = column == 0, end = column == pair.lastIndex)
                    when {
                        // The rest: a quiet cell of its own (no shade over a picture: theme roles only)
                        index == 3 && more > 0 -> Box(
                            Modifier.size(cell).clip(shape).background(MaterialTheme.colorScheme.secondaryContainer).opens(picture, actions),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+${more + 1}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        pair.size == 1 -> MmsImage(picture.id, width, Modifier.mediaOrigin(picture.id.toString(), shape).clip(shape).opens(picture, actions), minHeight = cell, maxHeight = cell)
                        else -> MmsImage(picture.id, cell, Modifier.mediaOrigin(picture.id.toString(), shape).clip(shape).opens(picture, actions), square = true)
                    }
                }
            }
        }
    }
}

/** A tile's own corners: Gallery's grid (its days steps). */
private val TILE_CORNER = 6.dp

/** A video (board 04): its first frame, a centred play button and its length on `surfaceContainerLowest`; no position line. */
@Composable
fun VideoTile(video: Attachment, width: Dp, actions: MmsBubbleActions, corners: MediaCorners) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { width.roundToPx() }
    val frame by produceState(VideoFrames.peek(video.id, px), video.id, px) { value = VideoFrames.load(context, video.id, px) }
    val loaded = frame
    val shape = corners.shape(first = true, last = true, start = true, end = true)
    Box(Modifier.width(width).mediaOrigin(video.id.toString(), shape).clip(shape).opens(video, actions), contentAlignment = Alignment.Center) {
        val bitmap = loaded?.bitmap
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio((bitmap.width.toFloat() / bitmap.height).coerceIn(0.75f, 1.8f)))
        } else {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceContainerHighest))
        }
        Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = stringResource(R.string.label_video), tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
        }
        loaded?.durationMs?.takeIf { it > 0 }?.let { duration ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            ) {
                Text(DateUtils.formatElapsedTime(duration / 1000), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
}

/**
 * A contact card (SPEC §4.8): avatar, name, the first number with its type; "Add to contacts" hands the vCard to Contacts, "Contact" opens the one already there.
 */
@Composable
fun ContactCard(card: Attachment, actions: MmsBubbleActions) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val resources = LocalResources.current
    val vcard by produceState<VCard?>(null, card.id) { value = withContext(Dispatchers.IO) { VCard.read(context, card.id) } }
    val read = vcard
    val phone = read?.phones?.firstOrNull()
    val person by produceState<Person?>(null, phone?.number) { value = phone?.number?.let { withContext(Dispatchers.IO) { app.people.of(it) } } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AddressAvatar(phone?.number ?: read?.name.orEmpty(), person, 40.dp)
            Column(Modifier.weight(1f)) {
                Text(read?.name ?: card.name ?: stringResource(R.string.label_contact), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                phone?.let {
                    val number = Region.display(context, it.number)
                    val type = it.typeLabel(resources)
                    Text(if (type != null) stringResource(R.string.label_number_with_type, number, type) else number, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val known = person
        OutlinedButton(onClick = { if (known != null) actions.openContact(known.uri) else actions.addContact(card) }, modifier = Modifier.fillMaxWidth().height(36.dp)) {
            Icon(painterResource(if (known != null) R.drawable.ic_person else R.drawable.ic_person_add), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(if (known != null) R.string.label_open_contact else R.string.menu_add_contact), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** A file, or a voice note until its player (2b) (SPEC §4.8): its icon on a 12 dp square, its name in one line, its type and size; a tap opens it in an app that can. */
@Composable
fun FileRow(file: Attachment, actions: MmsBubbleActions) {
    val context = LocalContext.current
    val size by produceState<Long?>(null, file.id) { value = withContext(Dispatchers.IO) { Attachments.size(context, file.id) } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).opens(file, actions),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(file.kind.icon()), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(file.name ?: stringResource(file.kind.label()), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val type = Attachments.typeLabel(file)
            Text(size?.let { stringResource(R.string.label_file_type_size, type, Formatter.formatShortFileSize(context, it)) } ?: type, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** An MMS part handed to another app to open: copied to the app's shared files (the provider's parts can't be read by other apps) and offered with read access for that one request. */
object Attachments {
    /** The part [id] as the provider serves its data (`content://mms/part/<id>`). */
    fun partUri(id: Long): Uri = ContentUris.withAppendedId("content://mms/part".toUri(), id)

    /**
     * Opens [attachment] in an app that can (`ACTION_VIEW`) from an activity's [context]: copied off the main thread, the app started on it. False when none can, or it couldn't be read. [choose]: always through the system's chooser (the viewer's Open with).
     */
    suspend fun open(context: Context, attachment: Attachment, choose: Boolean = false): Boolean {
        val uri = shared(context, attachment) ?: return false
        val intent = Intent(Intent.ACTION_VIEW).setDataAndTypeAndNormalize(uri, attachment.contentType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(if (choose) Intent.createChooser(intent, null) else intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** The system's share sheet with [attachment] (the viewer's Share). False when it couldn't be read. */
    suspend fun share(context: Context, attachment: Attachment): Boolean {
        val uri = shared(context, attachment) ?: return false
        val type = savedType(attachment.contentType)
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        return try {
            context.startActivity(Intent.createChooser(send, null))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** [attachment] as a clip for the clipboard (the viewer's Copy picture): its copy's address, which the system lets the app that pastes read. */
    suspend fun clip(context: Context, attachment: Attachment): ClipData? {
        val uri = shared(context, attachment) ?: return null
        return ClipData.newUri(context.contentResolver, fileName(attachment), uri)
    }

    /** The part's copy in `cache/shared` as this app's FileProvider serves it; null when it couldn't be read. */
    suspend fun shared(context: Context, attachment: Attachment): Uri? {
        val file = withContext(Dispatchers.IO) { copy(context, attachment) } ?: return null
        return FileProvider.getUriForFile(context, context.packageName + MmsFiles.AUTHORITY_SUFFIX, file)
    }

    /**
     * Saves [attachment] in the phone's pictures or videos (the viewer's Save, SPEC §5.7): `Pictures/Messages` or `Movies/Messages` through MediaStore, which needs no permission for the app's own files; its date taken the message's. The new item's address, or null when it failed (half a copy is removed).
     */
    suspend fun saveToGallery(context: Context, attachment: Attachment, date: Long): Uri? = withContext(Dispatchers.IO) {
        val video = attachment.kind == AttachmentKind.VIDEO
        val collection = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, savedName(attachment, date))
            put(MediaStore.MediaColumns.MIME_TYPE, savedType(attachment.contentType))
            put(MediaStore.MediaColumns.RELATIVE_PATH, (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/" + SAVED_FOLDER)
            put(MediaStore.MediaColumns.DATE_TAKEN, date)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val item = try {
            resolver.insert(collection, values)
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        try {
            resolver.openInputStream(partUri(attachment.id))?.use { input -> resolver.openOutputStream(item)?.use { input.copyTo(it) } ?: throw IllegalStateException("no output") } ?: throw IllegalStateException("no data")
            resolver.update(item, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            item
        } catch (_: Exception) {
            runCatching { resolver.delete(item, null, null) }
            null
        }
    }

    /** A saved picture's name: the sender's, else "MMS_20261201_103512" with the type's extension (MediaStore numbers a name already taken). */
    private fun savedName(attachment: Attachment, date: Long): String {
        if (!attachment.name.isNullOrBlank()) return fileName(attachment)
        val stamp = STAMP.format(Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()))
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(savedType(attachment.contentType))?.let { ".$it" }.orEmpty()
        return "MMS_$stamp$extension"
    }

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)

    /** The type a saved copy is given: lower case, without parameters, and the old JPEG names as MediaStore and the type map know them. */
    internal fun savedType(contentType: String): String = when (val type = Intent.normalizeMimeType(contentType) ?: contentType) {
        "image/jpg", "image/pjpeg" -> "image/jpeg"
        else -> type
    }

    /** The folder saved pictures and videos go to, in Pictures and Movies (the app's English name, as AOSP Messaging's "Messaging"). */
    private const val SAVED_FOLDER = "Messages"

    /** The part copied to `cache/shared/<part>/<name>`: a folder per part, so two parts of one name don't overwrite each other; cleared after a day ([MmsFiles.tidy]). */
    private fun copy(context: Context, attachment: Attachment): File? = try {
        val dir = File(context.cacheDir, "shared/${attachment.id}").apply { mkdirs() }
        val file = File(dir, fileName(attachment))
        // A copy already whole is used again: another app may be reading it (pasted, shared), and rewriting it in place would cut it short
        val partSize = size(context, attachment.id)
        if (!(file.exists() && partSize != null && file.length() == partSize)) {
            // Written aside and renamed over: a reader never sees half a file, two writers never mix
            val part = File.createTempFile("copy", ".part", dir)
            try {
                context.contentResolver.openInputStream(partUri(attachment.id))?.use { input -> part.outputStream().use { input.copyTo(it) } } ?: throw IllegalStateException("no data")
                if (!part.renameTo(file)) throw IllegalStateException("not renamed")
            } finally {
                part.delete()
            }
        }
        file
    } catch (_: Exception) {
        null
    }

    /** The sender's file name made safe (no folders, no "." or "..", at most 100 characters and 200 bytes keeping its extension: the file system allows 255 bytes), else the kind and part with an extension from the type. */
    internal fun fileName(attachment: Attachment): String {
        val given = attachment.name?.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "_")?.trim()?.trim('.')
        if (!given.isNullOrBlank()) {
            if (given.length <= MAX_NAME && given.toByteArray().size <= MAX_BYTES) return given
            val extension = given.substringAfterLast('.', "").take(10).let { if (it.isEmpty()) "" else ".$it" }
            var stem = given.dropLast(extension.length).take(MAX_NAME - extension.length)
            while (stem.isNotEmpty() && (stem + extension).toByteArray().size > MAX_BYTES) stem = stem.dropLast(1)
            return stem + extension
        }
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(attachment.contentType)?.let { ".$it" }.orEmpty()
        return "${attachment.kind.name.lowercase()}-${attachment.id}$extension"
    }

    private const val MAX_NAME = 100
    private const val MAX_BYTES = 200

    fun size(context: Context, id: Long): Long? = try {
        context.contentResolver.openFileDescriptor(partUri(id), "r")?.use { it.statSize.takeIf { size -> size >= 0 } }
    } catch (_: Exception) {
        null
    }

    /** "PDF", "JPG", "MP3": the type as a file's extension, upper case; the kind's name without one. */
    fun typeLabel(attachment: Attachment): String =
        attachment.name?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= 5 }?.uppercase()
            ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(attachment.contentType)?.uppercase()
            ?: attachment.contentType.substringAfter('/').uppercase()
}

/**
 * A contact card's name and numbers, read from its vCard (2.1 as Android exports it, 3.0, 4.0): FN, else N; TEL with its type. Properties may carry a group ("item1.TEL", as an iPhone writes them), quoted-printable values with a CHARSET, escaped commas and semicolons, folded lines.
 */
class VCard(val name: String?, val phones: List<PhoneNumber>) {
    /** A number and its vCard type ("CELL", "WORK", …), if any. */
    class PhoneNumber(val number: String, val type: String?) {
        /** The type as Contacts names it ("Mobile", "Work"), lower case as in "+48 694 220 118, work"; null for none or one Contacts doesn't know. */
        fun typeLabel(resources: Resources): String? {
            val kind = when (type?.uppercase()) {
                "CELL", "MOBILE" -> Phone.TYPE_MOBILE
                "WORK" -> Phone.TYPE_WORK
                "HOME" -> Phone.TYPE_HOME
                "FAX" -> Phone.TYPE_FAX_WORK
                "PAGER" -> Phone.TYPE_PAGER
                "MAIN", "PREF" -> Phone.TYPE_MAIN
                else -> return null
            }
            return Phone.getTypeLabel(resources, kind, null)?.toString()?.lowercase()
        }
    }

    companion object {
        fun read(context: Context, partId: Long): VCard? = try {
            context.contentResolver.openInputStream(Attachments.partUri(partId))?.use { it.readBytes().decodeToString() }?.let(::parse)
        } catch (_: Exception) {
            null
        }

        /** The name and numbers of the first card in [text]. */
        fun parse(text: String): VCard {
            var fn: String? = null
            var n: String? = null
            val phones = ArrayList<PhoneNumber>()
            for (line in unfold(text)) {
                val colon = line.indexOf(':').takeIf { it > 0 } ?: continue
                val head = line.substring(0, colon).split(';')
                val property = head.first().substringAfterLast('.').uppercase()
                val params = head.drop(1)
                if (property == "END") break
                if (property != "FN" && property != "N" && property != "TEL") continue
                val value = decode(line.substring(colon + 1), params)
                when (property) {
                    "FN" -> fn = unescape(value).trim().takeIf { it.isNotEmpty() }
                    "N" -> n = value.split(Regex("(?<!\\\\);")).map { unescape(it).trim() }.let { parts -> listOfNotNull(parts.getOrNull(1), parts.getOrNull(0)) }
                        .filter { it.isNotEmpty() }.joinToString(" ").takeIf { it.isNotEmpty() }
                    "TEL" -> {
                        val number = value.trim().removePrefix("tel:").trim()
                        if (number.isNotEmpty()) phones += PhoneNumber(number, type(params))
                    }
                }
            }
            return VCard(fn ?: n, phones)
        }

        /** Lines with their folds joined: a line starting with a space or tab continues the one before; a quoted-printable line ending in "=" continues on the next. */
        private fun unfold(text: String): List<String> {
            val lines = ArrayList<String>()
            for (raw in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
                val last = lines.lastOrNull()
                when {
                    // A quoted-printable soft break first: the next line is its value's rest, even when it starts with a space
                    last != null && last.endsWith("=") && quotedPrintable(last) -> lines[lines.size - 1] = last.dropLast(1) + raw
                    last != null && (raw.startsWith(" ") || raw.startsWith("\t")) -> lines[lines.size - 1] = last + raw.substring(1)
                    else -> lines += raw
                }
            }
            return lines
        }

        private fun quotedPrintable(line: String) = line.substringBefore(':').uppercase().contains("QUOTED-PRINTABLE")

        /** A value in quoted-printable (vCard 2.1) decoded with its CHARSET (UTF-8 if none). */
        private fun decode(value: String, params: List<String>): String {
            val upper = params.map { it.uppercase() }
            if (upper.none { it == "QUOTED-PRINTABLE" || it == "ENCODING=QUOTED-PRINTABLE" }) return value
            val charset = params.firstOrNull { it.uppercase().startsWith("CHARSET=") }?.substringAfter('=')?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
            val bytes = ByteArrayOutputStream()
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '=' && i + 2 < value.length && hexDigit(value[i + 1]) && hexDigit(value[i + 2])) {
                    bytes.write(value.substring(i + 1, i + 3).toInt(16))
                    i += 3
                    continue
                }
                // A character left as it is (not encoded, though it should be): its bytes in the card's charset
                bytes.write(c.toString().toByteArray(charset))
                i++
            }
            return String(bytes.toByteArray(), charset)
        }

        private fun hexDigit(c: Char) = c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'

        /** vCard escapes (a backslash before a backslash, a comma, a semicolon, or "n" for a line break) read in one pass, so an escaped backslash before a comma stays a backslash and a comma. */
        private fun unescape(value: String): String {
            val out = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (val next = value[i + 1]) {
                        'n', 'N' -> out.append(' ')
                        else -> out.append(next)
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }

        /** The TEL's type: "TYPE=CELL", "type=cell,voice", or a bare "CELL" (2.1); the first that isn't "VOICE" or "PREF". */
        private fun type(params: List<String>): String? = params.flatMap { param ->
            val value = if (param.contains('=')) param.takeIf { it.substringBefore('=').equals("TYPE", ignoreCase = true) }?.substringAfter('=') else param
            value?.trim('"')?.split(',').orEmpty()
        }.map { it.uppercase() }.firstOrNull { it.isNotEmpty() && it != "VOICE" && it != "PREF" && it != "INTERNET" }
    }
}

/** A video's first frame (scaled to the bubble's width) and length, read once per part; at most 16 MB of frames kept. */
internal object VideoFrames {
    class Frame(val bitmap: Bitmap?, val durationMs: Long)

    private val cache = object : LruCache<String, Frame>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Frame): Int = value.bitmap?.allocationByteCount ?: 1
    }

    fun peek(id: Long, px: Int): Frame? = cache.get("$id@$px")

    suspend fun load(context: Context, id: Long, px: Int): Frame = cache.get("$id@$px") ?: withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        val frame = try {
            retriever.setDataSource(context, Attachments.partUri(id))
            // Never larger than the bubble: at most its width, and twice that in height (a tall frame is cropped to 0.75 anyway)
            val bitmap = retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px * 2)
            Frame(bitmap, retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0)
        } catch (_: Throwable) {
            // Not a video the phone can read, or too large: the tile shows without its frame
            Frame(null, 0)
        } finally {
            runCatching { retriever.release() }
        }
        cache.put("$id@$px", frame)
        frame
    }
}
