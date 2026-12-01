package sh.hnet.messages.mms

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.ContactsContract
import android.provider.OpenableColumns
import android.telephony.CarrierConfigManager
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.MmsLimits
import sh.hnet.messages.model.MmsPacking
import sh.hnet.messages.model.OutgoingAttachment

/**
 * The attachments of messages being written (SPEC §5.4.6, LOGIKA §8), each conversation's in its own folder of the app's files (`files/outgoing/<thread>/`, kept with the draft until sent or removed): a picture decoded (HEIC too) and scaled to the carrier's box, encoded as JPEG at a stepped quality until it fits one MMS – its EXIF, with any location, doesn't go along –; a GIF that fits goes as it is (it moves); a video, a contact card or a file goes as it is, refused when it can't fit. Blocking: off the main thread.
 */
object OutgoingFiles {
    fun dir(context: Context, threadId: Long): File = File(context.filesDir, "outgoing/$threadId")

    /** The prepared file: its path is kept relative to `files/outgoing/` ("<thread>/<id>"), so it stays found when the conversation's thread changes. */
    fun file(context: Context, attachment: OutgoingAttachment): File = File(File(context.filesDir, "outgoing"), attachment.file)

    /** The prepared file as the app's FileProvider serves it (the composer's previews, the system's viewers). */
    fun uri(context: Context, attachment: OutgoingAttachment): Uri =
        FileProvider.getUriForFile(context, context.packageName + MmsFiles.AUTHORITY_SUFFIX, file(context, attachment))

    /**
     * [uri] (a photo picker's, a file picker's, the keyboard's, the camera's) prepared for an MMS of [threadId]; null when it can't be read. [type] when the source doesn't say.
     */
    fun add(context: Context, threadId: Long, uri: Uri, limits: MmsLimits, type: String? = null): OutgoingAttachment? = try {
        val resolver = context.contentResolver
        val mime = (resolver.getType(uri) ?: type ?: extensionType(uri.lastPathSegment)).lowercase().let { if (it == "image/jpg") "image/jpeg" else it }
        val name = displayName(resolver, uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
        val kind = AttachmentKind.of(mime) ?: AttachmentKind.FILE
        val id = UUID.randomUUID().toString()
        val dir = dir(context, threadId).apply { mkdirs() }
        val size = sizeOf(resolver, uri)
        val prepared = when {
            kind == AttachmentKind.PHOTO && !(mime == "image/gif" && size != null && size <= limits.budget) -> picture(resolver, uri, dir, id, name, limits)
            // Too large and not made smaller: kept only as a note, so the composer can say so
            size != null && size > limits.budget -> OutgoingAttachment(id, kind, mime, name, size, tooLarge = true)
            else -> copy(resolver, uri, dir, id, kind, mime, name, limits)
        }
        if (prepared.file.isEmpty()) prepared else prepared.copy(file = "$threadId/${prepared.file}")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't take an attachment: ${e.javaClass.simpleName}")
        null
    }

    /** A contact (the contact picker's [contact], a `Contacts` address) as its vCard (`text/x-vcard`), named after the contact. */
    fun addContact(context: Context, threadId: Long, contact: Uri, limits: MmsLimits): OutgoingAttachment? = try {
        val resolver = context.contentResolver
        var lookup: String? = null
        var name: String? = null
        resolver.query(contact, arrayOf(ContactsContract.Contacts.LOOKUP_KEY, ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                lookup = c.getString(0)
                name = c.getString(1)
            }
        }
        val key = lookup ?: throw IllegalStateException("no contact")
        val vcard = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, key)
        val bytes = resolver.openInputStream(vcard)?.use { it.readBytes() } ?: throw IllegalStateException("no vCard")
        val id = UUID.randomUUID().toString()
        val dir = dir(context, threadId).apply { mkdirs() }
        File(dir, id).writeBytes(bytes)
        val shown = name?.takeIf { it.isNotBlank() } ?: "contact"
        OutgoingAttachment(id, AttachmentKind.CONTACT, CONTACT_TYPE, "$shown.vcf", bytes.size.toLong(), tooLarge = bytes.size > limits.budget, file = "$threadId/$id")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't take a contact: ${e.javaClass.simpleName}")
        null
    }

    /** At start: removes the attachment files no draft refers to (a conversation deleted with its draft, a send the process ended in), older than a day. */
    fun tidy(context: Context, drafts: List<sh.hnet.messages.data.Draft>) {
        val used = drafts.flatMap { draft -> runCatching { Json.decodeFromString<List<OutgoingAttachment>>(draft.attachments) }.getOrNull().orEmpty() }.mapTo(HashSet()) { it.file }
        val root = File(context.filesDir, "outgoing")
        val old = System.currentTimeMillis() - DAY_MS
        root.listFiles()?.forEach { dir ->
            dir.listFiles()?.filter { "${dir.name}/${it.name}" !in used && it.lastModified() < old }?.forEach { it.delete() }
            if (dir.listFiles()?.isEmpty() == true) dir.delete()
        }
    }

    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /** Removes one attachment's file. */
    fun remove(context: Context, attachment: OutgoingAttachment) {
        if (attachment.file.isNotEmpty()) file(context, attachment).delete()
    }

    /** At start: the camera app's pictures and videos (`cache/capture/`) no attachment needs any more. */
    fun tidyCaptures(context: Context) {
        // Only old ones: the process may have been ended while the camera app was open, and the capture comes back to this start (review)
        val before = System.currentTimeMillis() - CAPTURE_KEEP_MS
        File(context.cacheDir, "capture").listFiles()?.forEach { if (it.lastModified() < before) it.delete() }
    }

    /** How long a capture may wait for its camera app and its preparation before the start sweeps it. */
    private const val CAPTURE_KEEP_MS = 60 * 60 * 1000L

    /**
     * A picture made to fit (LOGIKA §8): scaled into the carrier's box in its own orientation, JPEG at 90, 80 … 50, and smaller by a quarter while even 50 is too large. A picture already inside the box and small enough is still encoded again, so its EXIF (and location) stays behind.
     */
    private fun picture(resolver: ContentResolver, uri: Uri, dir: File, id: String, name: String, limits: MmsLimits): OutgoingAttachment {
        var original = 0 to 0
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            original = info.size.width to info.size.height
            val (width, height) = MmsPacking.pictureSize(info.size.width, info.size.height, limits)
            decoder.setTargetSize(width, height)
            // Software: its pixels are compressed here
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val file = File(dir, id)
        var scale = 1.0
        // JPEG has no transparency: a sticker's or a logo's see-through parts on white, not black (review)
        val opaque = if (bitmap.hasAlpha()) createBitmap(bitmap.width, bitmap.height).also { Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) } } else bitmap
        if (opaque !== bitmap) bitmap.recycle()
        var current: Bitmap = opaque
        try {
            while (true) {
                for (quality in MmsPacking.QUALITIES) {
                    FileOutputStream(file).use { current.compress(Bitmap.CompressFormat.JPEG, quality, it) }
                    if (file.length() <= limits.budget) {
                        val scaled = current.width != original.first || current.height != original.second || quality < MmsPacking.QUALITIES.first()
                        return OutgoingAttachment(id, AttachmentKind.PHOTO, JPEG, jpegName(name), file.length(), scaled = scaled, file = id, width = current.width, height = current.height)
                    }
                }
                scale *= MmsPacking.SHRINK
                val width = (opaque.width * scale).roundToInt()
                val height = (opaque.height * scale).roundToInt()
                if (minOf(width, height) < MIN_SIDE) {
                    // Can't be made small enough: too large, said as such (not "couldn't read"), nothing of it kept
                    val tried = file.length()
                    file.delete()
                    return OutgoingAttachment(id, AttachmentKind.PHOTO, JPEG, jpegName(name), tried, tooLarge = true)
                }
                if (current !== opaque) current.recycle()
                current = opaque.scale(width, height)
            }
        } finally {
            if (current !== opaque) current.recycle()
            opaque.recycle()
        }
    }

    private fun copy(resolver: ContentResolver, uri: Uri, dir: File, id: String, kind: AttachmentKind, mime: String, name: String, limits: MmsLimits): OutgoingAttachment {
        val file = File(dir, id)
        var copied = 0L
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    copied += read
                    // A source that didn't tell its size and turns out too large: not kept
                    if (copied > limits.budget) {
                        output.close()
                        file.delete()
                        return OutgoingAttachment(id, kind, mime, name, copied, tooLarge = true)
                    }
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IllegalStateException("no data")
        return OutgoingAttachment(id, kind, mime, name, copied, file = id)
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Exception) {
        null
    }

    private fun sizeOf(resolver: ContentResolver, uri: Uri): Long? = try {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
            ?: resolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { size -> size >= 0 } }
    } catch (_: Exception) {
        null
    }

    private fun extensionType(name: String?): String =
        name?.substringAfterLast('.', "")?.lowercase()?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) } ?: OCTET_STREAM

    /** A picture encoded again as JPEG keeps its name with the extension changed: "IMG_1234.HEIC" goes as "IMG_1234.jpg". */
    private fun jpegName(name: String): String = name.substringBeforeLast('.', name) + ".jpg"

    /**
     * The carrier's MMS limits for [subId] (its configuration; the defaults are the owner's Orange's). The configuration's MMS keys keep MmsConfig's old names without a type suffix (`:diag`), read by the constants.
     */
    fun limits(context: Context, subId: Int): MmsLimits = try {
        val readable = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        val config = if (!readable) null else context.getSystemService(CarrierConfigManager::class.java)?.getConfigForSubId(
            subId,
            CarrierConfigManager.KEY_MMS_MAX_MESSAGE_SIZE_INT,
            CarrierConfigManager.KEY_MMS_MAX_IMAGE_WIDTH_INT,
            CarrierConfigManager.KEY_MMS_MAX_IMAGE_HEIGHT_INT,
            CarrierConfigManager.KEY_MMS_SUBJECT_MAX_LENGTH_INT,
            CarrierConfigManager.KEY_MMS_SMS_TO_MMS_TEXT_THRESHOLD_INT,
        )
        val defaults = MmsLimits()
        if (config == null) {
            defaults
        } else {
            MmsLimits(
                maxBytes = config.getInt(CarrierConfigManager.KEY_MMS_MAX_MESSAGE_SIZE_INT, defaults.maxBytes).takeIf { it > MmsLimits.OVERHEAD * 2 } ?: defaults.maxBytes,
                maxWidth = config.getInt(CarrierConfigManager.KEY_MMS_MAX_IMAGE_WIDTH_INT, defaults.maxWidth).takeIf { it > 0 } ?: defaults.maxWidth,
                maxHeight = config.getInt(CarrierConfigManager.KEY_MMS_MAX_IMAGE_HEIGHT_INT, defaults.maxHeight).takeIf { it > 0 } ?: defaults.maxHeight,
                subjectMax = config.getInt(CarrierConfigManager.KEY_MMS_SUBJECT_MAX_LENGTH_INT, defaults.subjectMax).takeIf { it > 0 } ?: defaults.subjectMax,
                textThreshold = config.getInt(CarrierConfigManager.KEY_MMS_SMS_TO_MMS_TEXT_THRESHOLD_INT, defaults.textThreshold),
            )
        }
    } catch (_: Exception) {
        // No permission to read it, or no telephony: the defaults
        MmsLimits()
    }

    private const val TAG = "OutgoingFiles"
    private const val JPEG = "image/jpeg"
    const val CONTACT_TYPE = "text/x-vcard"
    private const val OCTET_STREAM = "application/octet-stream"

    /** A picture isn't made smaller than this on its shorter side: past it, it can't go. */
    private const val MIN_SIDE = 64
}
