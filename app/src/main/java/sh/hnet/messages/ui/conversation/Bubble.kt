@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import sh.hnet.messages.model.Codes
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.ui.platform.LocalDensity
import sh.hnet.messages.model.Reaction
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import sh.hnet.messages.ui.components.formatCount
import android.content.ClipData
import android.net.Uri
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.mms.MmsSendState
import sh.hnet.messages.mms.MmsState
import sh.hnet.messages.model.Attachment
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.Box as MessageBox
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.Delivery
import sh.hnet.messages.model.Emoji
import sh.hnet.messages.model.GroupPosition
import sh.hnet.messages.model.Message
import sh.hnet.messages.model.Transport
import sh.hnet.messages.ui.components.AddressAvatar
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.dateTime
import sh.hnet.messages.ui.components.timeOfDay
import sh.hnet.messages.ui.list.icon
import sh.hnet.messages.ui.list.label

/** The width of a bubble with media, a contact card or a not downloaded MMS (board 04). */
private val MMS_CARD_WIDTH = 240.dp

/** The frame of the selected color around a selected bubble's media. */
private val SELECTED_FRAME = 4.dp

/** The outer corners of a bubble, and the ones between bubbles of a group on the sender's side (SPEC §4.1). */
private val OUTER = 20.dp
private val INNER = 6.dp

/** The avatar's lane beside received bubbles in a group: a 32 dp avatar and 8 dp (SPEC §4.1). */
private val LANE = 40.dp

/**
 * One message of the conversation (SPEC §4.1): in a group the sender's name over the group's first bubble and the avatar beside its last, the bubble, and the meta line under the group's last one – or under any bubble for 4 s after a tap.
 *
 * @param senderName The name a group shows over the sender's first bubble
 * @param maxWidth The widest a bubble grows (75 % of the screen, at most 480 dp)
 * @param selected The bubble is in the selection (SPEC §5.3.6): `primary`, all its corners round
 * @param onLongPress Starts the selection with it, or adds it
 * @param onMessageNumber Opens the conversation with a number found in the text
 */
@Composable
fun BubbleRow(
    item: ConversationItem.Bubble,
    group: Boolean,
    sender: Person?,
    senderName: String?,
    maxWidth: Dp,
    revealed: Boolean,
    selected: Boolean,
    stillWaiting: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onMessageNumber: (String) -> Unit,
    modifier: Modifier = Modifier,
    reactions: List<Reaction> = emptyList(),
    onReactions: () -> Unit = {},
) {
    val message = item.message
    val own = message.own
    val lane = group && !own
    Column(
        horizontalAlignment = if (own) Alignment.End else Alignment.Start,
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (item.position.startsGroup) 12.dp else 2.dp),
    ) {
        if (item.showSender && senderName != null) {
            Text(
                senderName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = LANE + 14.dp, bottom = 2.dp),
            )
        }
        // The reactions' chip hangs 12 dp below the bubble (more with larger fonts): the row keeps that room, so the avatar stays by its bubble (review)
        val chipRoom = if (reactions.isEmpty()) 0.dp else 12.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(bottom = chipRoom)) {
            if (lane) {
                Box(Modifier.width(LANE)) {
                    if (item.position.endsGroup) AddressAvatar(message.sender.orEmpty(), sender, 32.dp)
                }
            }
            if (reactions.isEmpty()) {
                Bubble(message, item.position, maxWidth, selected, onTap, onLongPress, onMessageNumber)
            } else {
                // The reactions' chip over the bubble's bottom edge at its far side (SPEC §4.1); the bubble at its own side when the chip is wider (review)
                Box(contentAlignment = if (own) Alignment.TopEnd else Alignment.TopStart) {
                    Bubble(message, item.position, maxWidth, selected, onTap, onLongPress, onMessageNumber)
                    ReactionChip(reactions, onReactions, Modifier.align(if (own) Alignment.BottomStart else Alignment.BottomEnd).offset(x = if (own) (-4).dp else 4.dp, y = 12.dp))
                }
            }
        }
        if (item.position.endsGroup || revealed || stillWaiting) {
            // The state line that says "Tap to …" takes the tap as the bubble does (owner, 1 Dec 2026: an MMS of a picture alone had nowhere to tap, its picture opens the viewer); SMS and MMS alike
            val retryHere = message.retryable(LocalMms.current.sendStates[message.id])
            val retryLabel = stringResource(R.string.button_retry)
            val taps = if (!retryHere) Modifier else Modifier.combinedClickable(interactionSource = null, indication = null, onClickLabel = retryLabel, onClick = onTap, onLongClick = onLongPress)
            MetaLine(message, stillWaiting, taps.padding(start = if (lane) LANE else 0.dp, top = 2.dp))
        }
    }
}

@Composable
private fun Bubble(message: Message, position: GroupPosition, maxWidth: Dp, selected: Boolean, onTap: () -> Unit, onLongPress: () -> Unit, onMessageNumber: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val clicks = Modifier.combinedClickable(onClick = onTap, onLongClick = onLongPress)
    if (!selected && message.attachments.isEmpty() && message.pending == null && message.subject == null && Emoji.onlyEmoji(message.text)) {
        // One to three emoji: large, without a bubble
        Text(message.text.trim(), fontSize = 40.sp, lineHeight = 48.sp, modifier = clicks)
        return
    }
    val shape = if (selected) RoundedCornerShape(OUTER) else bubbleShape(message.own, position)
    val (container, content) = when {
        selected -> colors.primary to colors.onPrimary
        message.box == MessageBox.FAILED -> colors.errorContainer to colors.onErrorContainer
        message.own -> colors.primaryContainer to colors.onPrimaryContainer
        else -> colors.surfaceContainerHigh to colors.onSurface
    }
    // While selecting, a tap anywhere on the bubble selects it
    val mms = LocalMms.current.let { actions ->
        if (actions.selecting) {
            actions.copy(download = { onTap() }, open = { onTap() }, addContact = { onTap() }, openContact = { onTap() }, longPress = onLongPress)
        } else {
            // Pictures and videos open in the viewer, knowing their message; the rest in other apps
            actions.copy(open = { attachment -> if (attachment.kind == AttachmentKind.PHOTO || attachment.kind == AttachmentKind.VIDEO) actions.view(message, attachment) else actions.open(attachment) }, longPress = onLongPress)
        }
    }
    val pending = message.pending
    if (pending != null) {
        PendingBubble(message, mms, shape, maxWidth, if (selected) colors.primary else colors.surfaceContainerHigh, Modifier.clip(shape).then(clicks))
        return
    }
    val pictures = message.attachments.filter { it.kind == AttachmentKind.PHOTO }
    val videos = message.attachments.filter { it.kind == AttachmentKind.VIDEO }
    val cards = message.attachments.filter { it.kind == AttachmentKind.CONTACT }
    // Voice notes play in the bubble (SPEC §4.6), sent and received; audio in other formats stays a file
    val voices = message.attachments.filter { it.kind == AttachmentKind.AUDIO && playableVoice(it) }
    val files = message.attachments.filter { it.kind == AttachmentKind.FILE || (it.kind == AttachmentKind.AUDIO && it !in voices) }
    val media = pictures.isNotEmpty() || videos.isNotEmpty()
    val hasWords = message.text.isNotBlank() || message.subject != null || cards.isNotEmpty() || files.isNotEmpty() || voices.isNotEmpty()
    val width = maxWidth.coerceAtMost(MMS_CARD_WIDTH)
    Surface(
        shape = shape,
        color = container,
        contentColor = content,
        modifier = Modifier.widthIn(max = maxWidth).then(if (media || cards.isNotEmpty() || voices.isNotEmpty()) Modifier.width(width) else Modifier).clip(shape).then(clicks),
    ) {
        Box {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // Each picture and video with its own corners, the bubble's where it fills one of them
                val corners = MediaCorners(bubbleCorners(message.own, position, selected), top = true, bottom = !hasWords)
                if (pictures.isNotEmpty()) PictureGrid(pictures, width, mms, corners.forLast(videos.isEmpty()))
                videos.forEachIndexed { index, video ->
                    val atTop = pictures.isEmpty() && index == 0
                    VideoTile(video, width, mms, if (atTop) corners.forLast(index == videos.lastIndex) else corners.below(index == videos.lastIndex))
                }
                if (hasWords) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = if (cards.isNotEmpty() || files.isNotEmpty() || voices.isNotEmpty()) 12.dp else 9.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        voices.forEach { VoiceNote(it, mms, sent = message.own) }
                        cards.forEach { ContactCard(it, mms) }
                        files.forEach { FileRow(it, mms) }
                        message.subject?.let { Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
                        if (message.text.isNotBlank()) LinkedText(message, onMessageNumber)
                        // A received one-time code: Copy code under the text (SPEC §4.1, §5.14); not while selecting (any bubble: a tap then selects; review)
                        val code = remember(message.text, message.own) { if (message.own) null else Codes.find(message.text)?.code }
                        if (code != null && !mms.selecting) CodeChip(code)
                    }
                }
            }
            // Selected, a frame of the selected color over the media's edge: the color itself would be hidden under them
            if (selected && media) Box(Modifier.matchParentSize().border(SELECTED_FRAME, colors.primary, shape))
        }
    }
}

/** The bubble's corners: 20 dp outside, 6 dp on the sender's side where it touches the group's other bubbles (SPEC §4.1). */
private fun bubbleShape(own: Boolean, position: GroupPosition): Shape {
    val (topStart, topEnd, bottomEnd, bottomStart) = bubbleCorners(own, position, selected = false)
    return RoundedCornerShape(topStart = topStart, topEnd = topEnd, bottomEnd = bottomEnd, bottomStart = bottomStart)
}

/** The bubble's corner radii – top start, top end, bottom end, bottom start –; a selected bubble is round all over. */
private fun bubbleCorners(own: Boolean, position: GroupPosition, selected: Boolean): List<Dp> {
    if (selected) return List(4) { OUTER }
    val above = if (position == GroupPosition.MIDDLE || position == GroupPosition.LAST) INNER else OUTER
    val below = if (position == GroupPosition.FIRST || position == GroupPosition.MIDDLE) INNER else OUTER
    return if (own) listOf(OUTER, above, below, OUTER) else listOf(above, OUTER, OUTER, below)
}

/**
 * The text with its links, numbers and addresses underlined in the bubble's own color (SPEC §5.3.3), found off the main thread. A link, e-mail or street address opens its app; a number opens a menu: Call, Message, Add to contacts, Copy.
 */
@Composable
private fun LinkedText(message: Message, onMessageNumber: (String) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val snackbars = LocalSnackbars.current
    val scope = rememberCoroutineScope()
    val links by produceState(emptyList<TextLink>(), message.key, message.text) {
        value = withContext(Dispatchers.Default) { Links.find(context.applicationContext, message.key, message.text) }
    }
    var phone by remember { mutableStateOf<String?>(null) }
    val noApp = stringResource(R.string.msg_no_app_for_link)
    val style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Simple, hyphens = Hyphens.None)
    val text = remember(message.text, links) {
        if (links.isEmpty()) {
            AnnotatedString(message.text)
        } else {
            buildAnnotatedString {
                append(message.text)
                links.forEach { link ->
                    if (link.start < 0 || link.end > message.text.length || link.start >= link.end) return@forEach
                    addLink(
                        LinkAnnotation.Clickable(link.kind.name, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) {
                            when (link.kind) {
                                LinkKind.PHONE -> phone = link.value
                                LinkKind.DATE -> scope.launch {
                                    val opened = withContext(Dispatchers.Default) { Links.openDate(context, message.text, link) }
                                    if (!opened) snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short)
                                }
                                else -> if (!Intents.openLink(context, link)) scope.launch { snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) }
                            }
                        },
                        link.start,
                        link.end,
                    )
                }
            }
        }
    }
    Box {
        Text(text, style = style, color = LocalContentColor.current)
        val number = phone
        DropdownMenuPopup(expanded = number != null, onDismissRequest = { phone = null }) {
            if (number != null) {
                val noAppFor: (Boolean) -> Unit = { opened -> if (!opened) scope.launch { snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) } }
                val items = listOf(
                    MenuAction(R.drawable.ic_call, R.string.menu_call) { noAppFor(Intents.dial(context, number)) },
                    MenuAction(R.drawable.ic_sms, R.string.menu_message) { onMessageNumber(number) },
                    MenuAction(R.drawable.ic_person_add, R.string.menu_add_contact) { noAppFor(Intents.addContact(context, number)) },
                    // No snackbar: the system shows its own confirmation of a copy
                    MenuAction(R.drawable.ic_content_copy, R.string.menu_copy) { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, number))) } },
                )
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                    items.forEachIndexed { index, item ->
                        DropdownMenuItem(
                            text = { Text(stringResource(item.label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(painterResource(item.icon), contentDescription = null, modifier = Modifier.size(20.dp)) },
                            shape = MenuDefaults.itemShape(index, items.size).shape,
                            onClick = {
                                phone = null
                                item.action()
                            },
                        )
                    }
                }
            }
        }
    }
}

private class MenuAction(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val action: () -> Unit)

/**
 * An MMS not downloaded (SPEC §4.7, board 04): "MMS message (size)" with Download while it waits for the user (automatic download off, or roaming) and the carrier's expiry; Downloading… with an indeterminate wavy line (the system reports no bytes); waiting for mobile data or for another try says so, with Retry; a failure says so in one sentence with Retry; expired says what happened, no action.
 */
@Composable
private fun PendingBubble(message: Message, mms: MmsBubbleActions, shape: Shape, maxWidth: Dp, container: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val pending = message.pending ?: return
    val colors = MaterialTheme.colorScheme
    // Selected (on primary): the quiet lines, the buttons and the progress in onPrimary too (the icon keeps its tonal circle), for contrast
    val selected = container == colors.primary
    val quiet = if (selected) colors.onPrimary else colors.onSurfaceVariant
    val expiredByDate = pending.expiry?.let { it < System.currentTimeMillis() } == true
    val state = mms.states[message.id] ?: if (expiredByDate) MmsState.EXPIRED else null
    val size = pending.size?.let { Formatter.formatShortFileSize(context, it) }
    // The icon on the family's tonal circle (secondaryContainer, as the file row and the contact avatars); a failure on errorContainer
    val failed = state == MmsState.FAILED
    val icon = when (state) {
        MmsState.EXPIRED -> R.drawable.ic_timer_off
        MmsState.FAILED -> R.drawable.ic_error
        MmsState.WAITING_FOR_DATA -> R.drawable.ic_signal_cellular_off
        else -> R.drawable.ic_photo
    }
    val title = when (state) {
        MmsState.EXPIRED -> stringResource(R.string.title_expired)
        MmsState.FAILED, MmsState.WAITING_FOR_DATA, MmsState.RETRYING -> stringResource(R.string.title_not_downloaded)
        else -> size?.let { stringResource(R.string.label_mms_size, it) } ?: stringResource(R.string.label_mms_message)
    }
    val line = when (state) {
        MmsState.DOWNLOADING -> stringResource(R.string.label_downloading)
        MmsState.WAITING_FOR_DATA -> stringResource(R.string.msg_mms_no_data)
        MmsState.RETRYING -> stringResource(R.string.msg_mms_retrying)
        MmsState.FAILED -> stringResource(R.string.msg_mms_failed)
        MmsState.EXPIRED -> stringResource(R.string.msg_mms_expired)
        null -> pending.expiry?.let { stringResource(R.string.label_expires, dateTime(it)) }
    }
    Surface(shape = shape, color = container, modifier = modifier.width(maxWidth.coerceAtMost(MMS_CARD_WIDTH)).clip(shape)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(if (failed) colors.errorContainer else colors.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), contentDescription = null, tint = if (failed) colors.onErrorContainer else colors.onSecondaryContainer, modifier = Modifier.size(24.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    line?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = quiet) }
                }
            }
            when (state) {
                MmsState.DOWNLOADING -> if (selected) LinearWavyProgressIndicator(Modifier.fillMaxWidth(), color = colors.onPrimary, trackColor = colors.primaryContainer) else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                null -> Button(onClick = { mms.download(message.id) }, colors = if (selected) ButtonDefaults.buttonColors(containerColor = colors.onPrimary, contentColor = colors.primary) else ButtonDefaults.buttonColors(), modifier = Modifier.fillMaxWidth().height(40.dp)) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.button_download), modifier = Modifier.padding(start = 8.dp))
                }
                MmsState.WAITING_FOR_DATA, MmsState.RETRYING, MmsState.FAILED -> OutlinedButton(
                    onClick = { mms.download(message.id) },
                    colors = if (selected) ButtonDefaults.outlinedButtonColors(contentColor = colors.onPrimary) else ButtonDefaults.outlinedButtonColors(),
                    border = if (selected) BorderStroke(1.dp, colors.onPrimary) else ButtonDefaults.outlinedButtonBorder(),
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.button_retry_download), modifier = Modifier.padding(start = 8.dp))
                }
                MmsState.EXPIRED -> Unit
            }
        }
    }
}

/** What MMS bubbles need from their screen: the states of those not downloaded, Download / Retry, and opening an attachment or a contact card. */
data class MmsBubbleActions(
    val states: Map<Long, MmsState> = emptyMap(),
    /** Where each MMS being sent stands: its state line (waiting for mobile data). */
    val sendStates: Map<Long, MmsSendState> = emptyMap(),
    val selecting: Boolean = false,
    val download: (Long) -> Unit = {},
    val open: (Attachment) -> Unit = {},
    /** A picture or video of a message opened in the viewer. */
    val view: (Message, Attachment) -> Unit = { _, _ -> },
    val addContact: (Attachment) -> Unit = {},
    val openContact: (Uri) -> Unit = {},
    /** The bubble's own long press, for the media that take its taps. */
    val longPress: () -> Unit = {},
)

val LocalMms = staticCompositionLocalOf { MmsBubbleActions() }

/** The time, and for one's own message its state (SPEC §5.3.4): quiet when all went well (`done`, `done_all`), words only when something needs attention. */
@Composable
private fun MetaLine(message: Message, stillWaiting: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(timeOfDay(context, message.date), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        if (!message.own) return@Row
        when (message.box) {
            MessageBox.SENT -> {
                val delivered = message.delivery == Delivery.DELIVERED
                StateIcon(if (delivered) R.drawable.ic_done_all else R.drawable.ic_done, stringResource(if (delivered) R.string.label_delivered else R.string.label_sent), colors.onSurfaceVariant)
            }
            // An MMS waiting for mobile data as an SMS waiting for service (owner, 1 Dec 2026: the same words, a tap sends it now, "Still no mobile data" for a moment when it can't); one sending or about to try again shows "Sending…"
            // One the carrier's server didn't take for now, tried again by itself, the same way: "Waiting for the server. Tap to send now." (owner, 1 Dec 2026)
            MessageBox.OUTBOX -> if (message.transport == Transport.MMS && LocalMms.current.sendStates[message.id].let { it == MmsSendState.WAITING_FOR_DATA || it == MmsSendState.RETRYING }) {
                val data = LocalMms.current.sendStates[message.id] == MmsSendState.WAITING_FOR_DATA
                if (stillWaiting) {
                    Text(stringResource(if (data) R.string.msg_still_no_data else R.string.msg_still_no_server), style = MaterialTheme.typography.labelSmall, color = colors.error)
                } else {
                    Text(stringResource(if (data) R.string.msg_waiting_data_retry else R.string.msg_waiting_server_retry), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            } else {
                CircularProgressIndicator(Modifier.size(12.dp), color = colors.onSurfaceVariant, strokeWidth = 1.5.dp)
                Text(stringResource(R.string.label_sending), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            // A tap sends it at once (the bubble's tap, as for a failed SMS)
            // A retry asked for that found no service again: said in the error color for a moment
            MessageBox.QUEUED -> if (stillWaiting) {
                Text(stringResource(R.string.msg_still_no_service), style = MaterialTheme.typography.labelSmall, color = colors.error)
            } else {
                Text(stringResource(if (message.transport == Transport.SMS) R.string.msg_waiting_retry else R.string.label_waiting_service), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            MessageBox.FAILED -> {
                StateIcon(R.drawable.ic_error, null, colors.error)
                // Tried again by a tap on its bubble (SPEC §5.3.4), an SMS and an MMS alike
                Text(stringResource(R.string.msg_not_sent_retry), style = MaterialTheme.typography.labelSmall, color = colors.error)
            }
            else -> Unit
        }
    }
}

@Composable
private fun StateIcon(@DrawableRes icon: Int, description: String?, tint: Color) {
    Icon(painterResource(icon), contentDescription = description, tint = tint, modifier = Modifier.size(14.dp))
}

/**
 * The reactions on a bubble (SPEC §4.1, §5.3.5): a 24 dp pill on surfaceContainerHighest without SPEC's 2 dp ring of the surface (owner, 2 Dec 2026: it read as an outline), one emoji per kind and the count when more than one person reacted; a tap opens the Reactions sheet.
 */
@Composable
private fun ReactionChip(reactions: List<Reaction>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val kinds = reactions.map { it.emoji }.distinct()
    val people = reactions.map { it.reactor }.distinct().size
    val description = stringResource(R.string.title_reactions)
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier.heightIn(min = 24.dp).clip(CircleShape).clickable(onClickLabel = description, onClick = onClick).semantics { contentDescription = "$description: ${kinds.joinToString(" ")}" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
            Text(kinds.joinToString(""), fontSize = 14.sp, lineHeight = 18.sp)
            if (people > 1) Text(formatCount(people), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Copy code (SPEC §4.1, §5.14): the family's outlined chip under the text; the code goes to the clipboard marked sensitive, and the system confirms it. */
@Composable
private fun CodeChip(code: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    AssistChip(
        onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(codeClip(code))) } },
        label = { Text(stringResource(R.string.button_copy_code)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_content_copy), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
    )
}
