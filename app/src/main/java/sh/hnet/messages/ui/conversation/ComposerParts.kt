@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.messages.R
import sh.hnet.messages.mms.MmsFiles
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.MmsLimits
import sh.hnet.messages.model.OutgoingAttachment

/** One item of the attachment menu: its icon, its label, what it does. */
class AttachItem(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val action: () -> Unit)

/**
 * The attachment menu (owner, 1 Dec 2026, over SPEC §4.4's tray: the keyboard stays, and the composer never moves): M3 Expressive's FAB menu opening up from Attach over the conversation – Photos, Camera, Video, Contact, File; Attach itself is its button. The subject isn't an attachment: its field comes with any MMS. The voice note is the mic in Send's place (2b-2), scheduling Send's long press (4a).
 */
@Composable
fun AttachMenu(open: Boolean, items: List<AttachItem>, enabled: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    FloatingActionButtonMenu(
        expanded = open,
        // At 10 attachments Attach is off (SPEC §5.4.6)
        button = { AttachButton(open, onToggle, enabled = enabled || open) },
        horizontalAlignment = Alignment.Start,
        modifier = modifier,
    ) {
        items.forEach { item ->
            FloatingActionButtonMenuItem(
                onClick = item.action,
                icon = { Icon(painterResource(item.icon), contentDescription = null) },
                text = { Text(stringResource(item.label)) },
            )
        }
    }
}

/**
 * The attachments above the field (SPEC §5.4.6): one scrolling row of 64 dp previews (12 dp corners, 10 dp apart), a file or a contact as a 132 × 64 dp chip, each with a 24 dp remove badge on `inverseSurface` at its top end; one being prepared shows the loading indicator; one too large is ringed in `error`. Under it, what applies: the too-large sentence in `error`, then pictures scaled and the number of MMS (owner, 1 Dec 2026: dropped, then wanted back).
 */
@Composable
fun AttachmentRow(attachments: List<OutgoingAttachment>, adding: Int, state: ComposerState, onRemove: (OutgoingAttachment) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 8.dp, end = 8.dp)) {
            items(attachments, key = { it.id }) { attachment -> AttachmentPreview(attachment, onRemove = { onRemove(attachment) }) }
            items(adding) {
                Box(Modifier.size(64.dp).clip(PREVIEW_SHAPE).background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    LoadingIndicator(Modifier.size(32.dp))
                }
            }
        }
        val limit = Formatter.formatShortFileSize(context, state.limits.maxBytes.toLong())
        state.tooLarge?.let { large ->
            Line(R.drawable.ic_error, stringResource(if (large.kind == AttachmentKind.VIDEO) R.string.msg_video_too_large else R.string.msg_file_too_large, limit), colors.error)
        }
        val split = state.mmsCount > 1
        when {
            state.scaled && split -> stringResource(R.string.msg_pictures_scaled_split, state.mmsCount)
            state.scaled -> stringResource(R.string.msg_pictures_scaled)
            split -> stringResource(R.string.msg_goes_as_mms, state.mmsCount)
            else -> null
        }?.let { Line(R.drawable.ic_compress, it, colors.onSurfaceVariant) }
    }
}

@Composable
private fun Line(@DrawableRes icon: Int, text: String, color: androidx.compose.ui.graphics.Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

private val PREVIEW_SHAPE = RoundedCornerShape(12.dp)

@Composable
private fun AttachmentPreview(attachment: OutgoingAttachment, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val media = attachment.kind == AttachmentKind.PHOTO || attachment.kind == AttachmentKind.VIDEO
    val ring = if (attachment.tooLarge) Modifier.border(2.dp, colors.error, PREVIEW_SHAPE) else Modifier
    val remove = stringResource(R.string.content_description_remove_attachment, attachment.name)
    Box(Modifier.padding(top = 4.dp, end = 4.dp)) {
        if (media && !attachment.tooLarge) {
            val px = with(LocalDensity.current) { 64.dp.roundToPx() }
            val preview by produceState<ImageBitmap?>(null, attachment.id) { value = withContext(Dispatchers.IO) { previewOf(OutgoingFiles.file(context, attachment), attachment.kind, px) } }
            Box(Modifier.size(64.dp).clip(PREVIEW_SHAPE).background(colors.surfaceContainerHigh).then(ring), contentAlignment = Alignment.Center) {
                preview?.let { Image(it, contentDescription = attachment.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                if (attachment.kind == AttachmentKind.VIDEO) {
                    Box(Modifier.size(24.dp).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(16.dp))
                    }
                }
            }
        } else {
            // A file, a contact card, or a picture or video too large: its kind, name and size
            Row(
                Modifier.width(132.dp).height(64.dp).clip(PREVIEW_SHAPE).background(colors.surfaceContainerHigh).then(ring).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val icon = when (attachment.kind) {
                    AttachmentKind.CONTACT -> R.drawable.ic_person
                    AttachmentKind.VIDEO -> R.drawable.ic_videocam
                    AttachmentKind.PHOTO -> R.drawable.ic_photo
                    else -> R.drawable.ic_attach_file
                }
                Icon(painterResource(icon), contentDescription = null, tint = if (attachment.tooLarge) colors.error else colors.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Column {
                    Text(attachment.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Formatter.formatShortFileSize(context, attachment.size), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset(x = 8.dp, y = (-8).dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(colors.inverseSurface)
                .clickable(onClick = onRemove)
                .semantics { contentDescription = remove },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = null, tint = colors.inverseOnSurface, modifier = Modifier.size(16.dp))
        }
    }
}

/** A prepared picture's or video's preview at [px] on its shorter side; null when it can't be read. */
private fun previewOf(file: java.io.File, kind: AttachmentKind, px: Int): ImageBitmap? = try {
    if (kind == AttachmentKind.VIDEO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px * 2, px * 2)?.asImageBitmap()
        } finally {
            runCatching { retriever.release() }
        }
    } else {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val scale = px.toFloat() / minOf(info.size.width, info.size.height).coerceAtLeast(1)
            if (scale < 1f) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }.asImageBitmap()
    }
} catch (_: Exception) {
    null
}

/**
 * The MMS's subject (SPEC §5.4.7): a 40 dp field above the text field and aligned with it (12 dp corners, `surfaceContainerHigh`, `bodyMedium`), placeholder "Subject", the count to the carrier's limit at its end; shown whenever the message is an MMS.
 */
@Composable
fun SubjectField(subject: TextFieldState, limits: MmsLimits, onFocused: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val placeholder = stringResource(R.string.hint_subject)
    BasicTextField(
        state = subject,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        lineLimits = TextFieldLineLimits.SingleLine,
        inputTransformation = InputTransformation.maxLengthTrim(limits.subjectMax),
        cursorBrush = SolidColor(colors.primary),
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(colors.surfaceContainerHigh, RoundedCornerShape(12.dp))
            // The keyboard comes for it: the attachment menu goes
            .onFocusChanged { if (it.isFocused) onFocused() }
            .semantics { contentDescription = placeholder },
        decorator = { inner ->
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (subject.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1)
                    inner()
                }
                Text(stringResource(R.string.label_subject_count, subject.text.length, limits.subjectMax), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        },
    )
}

/** The camera app's picture or video for a message (SPEC §4.4; W11: the family's Camera takes `IMAGE_CAPTURE` and `VIDEO_CAPTURE`). */
object Capture {
    /** The family's Camera: asked by name when it takes the capture (owner, 1 Dec 2026: its screen, not another camera app's, as Gallery's picker for photos). */
    private const val CAMERA = "sh.hnet.camera"

    /** The capture's intent: to the family's Camera when it takes [action], else to whichever camera app the system picks. */
    fun intent(context: Context, action: String): Intent {
        val family = Intent(action).setPackage(CAMERA)
        return if (context.packageManager.resolveActivity(family, PackageManager.ResolveInfoFlags.of(0)) != null) family else Intent(action)
    }

    /** Whether an app takes [action]: the tile shows only then. */
    fun offered(context: Context, action: String): Boolean =
        context.packageManager.queryIntentActivities(Intent(action), PackageManager.ResolveInfoFlags.of(0)).isNotEmpty()

    /** A new file in `cache/capture/` for the camera app to write, as the app's FileProvider serves it. Earlier ones are left: each goes once its copy is prepared ([delete]), and the start sweeps old ones (review: a sweep here deleted a capture still being prepared). */
    fun file(context: Context, extension: String): Uri? = try {
        val dir = File(context.cacheDir, "capture").apply { mkdirs() }
        val file = File(dir, "capture-${System.currentTimeMillis()}.$extension").apply { createNewFile() }
        FileProvider.getUriForFile(context, context.packageName + MmsFiles.AUTHORITY_SUFFIX, file)
    } catch (_: Exception) {
        null
    }

    /** The camera app's file, once its copy is prepared or the capture was cancelled. */
    fun delete(context: Context, uri: Uri) {
        uri.lastPathSegment?.let { File(File(context.cacheDir, "capture"), it).delete() }
    }
}

/** `IMAGE_CAPTURE` into a file of ours, as AndroidX's TakePicture, asked of the family's Camera when it is there ([Capture.intent]); the camera app gets the right to write the file. */
class CapturePicture : ActivityResultContract<Uri, Boolean>() {
    override fun createIntent(context: Context, input: Uri): Intent = Capture.intent(context, MediaStore.ACTION_IMAGE_CAPTURE)
        .putExtra(MediaStore.EXTRA_OUTPUT, input)
        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .also { it.clipData = ClipData.newRawUri(null, input) }

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean = resultCode == Activity.RESULT_OK
}

/**
 * `VIDEO_CAPTURE` into a file of ours, with the carrier's limit as `EXTRA_SIZE_LIMIT` (LOGIKA §8: videos aren't made smaller, so the camera keeps to the limit) and the low quality MMS videos are made in; the camera app gets the right to write the file.
 */
class CaptureVideoWithLimit : ActivityResultContract<Pair<Uri, Long>, Boolean>() {
    override fun createIntent(context: Context, input: Pair<Uri, Long>): Intent {
        val (uri, limit) = input
        return Capture.intent(context, MediaStore.ACTION_VIDEO_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .putExtra(MediaStore.EXTRA_SIZE_LIMIT, limit)
            .putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 0)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .also { it.clipData = ClipData.newRawUri(null, uri) }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean = resultCode == Activity.RESULT_OK
}

/**
 * Photos and videos picked in the family's Gallery (owner, 1 Dec 2026: its picker, not the system's sheet, so picking looks as in the rest of the family): `PICK` for photos and videos, answered with MediaStore addresses and a read grant (`data` for one, `ClipData` for several). The input is how many still fit in the message: several up to that many (`EXTRA_PICK_IMAGES_MAX`, as the system's photo picker takes it – Gallery to honor it, noted in its CLAUDE.md), one alone when only one does. Without Gallery the system's photo picker stays ([offered]).
 */
class PickInGallery : ActivityResultContract<Int, List<Uri>>() {
    override fun createIntent(context: Context, input: Int): Intent = intent()
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, input > 1)
        .putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, input.coerceAtLeast(1))

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val clip = intent.clipData
        return if (clip != null && clip.itemCount > 0) (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } else listOfNotNull(intent.data)
    }

    companion object {
        private const val GALLERY = "sh.hnet.gallery"

        private fun intent() = Intent(Intent.ACTION_PICK)
            .setPackage(GALLERY)
            .setType("image/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)

        /** Whether Gallery is there to pick in. */
        fun offered(context: Context): Boolean = context.packageManager.resolveActivity(intent(), PackageManager.ResolveInfoFlags.of(0)) != null
    }
}
