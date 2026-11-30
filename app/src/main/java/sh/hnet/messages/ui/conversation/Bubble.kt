@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import android.content.ClipData
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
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
    stillNoService: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onMessageNumber: (String) -> Unit,
    modifier: Modifier = Modifier,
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
        Row(verticalAlignment = Alignment.Bottom) {
            if (lane) {
                Box(Modifier.width(LANE)) {
                    if (item.position.endsGroup) AddressAvatar(message.sender.orEmpty(), sender, 32.dp)
                }
            }
            Bubble(message, item.position, maxWidth, selected, onTap, onLongPress, onMessageNumber)
        }
        if (item.position.endsGroup || revealed || stillNoService) MetaLine(message, stillNoService, Modifier.padding(start = if (lane) LANE else 0.dp, top = 2.dp))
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
    val pending = message.pending
    if (pending != null) {
        PendingBubble(message, shape, maxWidth, if (selected) colors.primary else colors.surfaceContainerHigh, Modifier.clip(shape).then(clicks))
        return
    }
    val pictures = message.attachments.filter { it.kind == AttachmentKind.PHOTO }
    val others = message.attachments.filter { it.kind != AttachmentKind.PHOTO }
    val hasWords = message.text.isNotBlank() || message.subject != null || others.isNotEmpty()
    Surface(
        shape = shape,
        color = container,
        contentColor = content,
        modifier = Modifier.widthIn(max = maxWidth).then(if (pictures.isNotEmpty()) Modifier.width(maxWidth) else Modifier).clip(shape).then(clicks),
    ) {
        Column {
            pictures.forEachIndexed { index, picture ->
                if (index > 0) Spacer(Modifier.size(2.dp))
                MmsImage(picture.id, maxWidth)
            }
            if (hasWords) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    others.forEach { attachment ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(painterResource(attachment.kind.icon()), contentDescription = null, modifier = Modifier.size(20.dp))
                            Text(attachment.name ?: stringResource(attachment.kind.label()), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    message.subject?.let { Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold) }
                    if (message.text.isNotBlank()) LinkedText(message, onMessageNumber)
                }
            }
        }
    }
}

/** The bubble's corners: 20 dp outside, 6 dp on the sender's side where it touches the group's other bubbles (SPEC §4.1). */
private fun bubbleShape(own: Boolean, position: GroupPosition): Shape {
    val above = if (position == GroupPosition.MIDDLE || position == GroupPosition.LAST) INNER else OUTER
    val below = if (position == GroupPosition.FIRST || position == GroupPosition.MIDDLE) INNER else OUTER
    return if (own) {
        RoundedCornerShape(topStart = OUTER, topEnd = above, bottomEnd = below, bottomStart = OUTER)
    } else {
        RoundedCornerShape(topStart = above, topEnd = OUTER, bottomEnd = OUTER, bottomStart = below)
    }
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

/** An MMS not downloaded (SPEC §4.7): its size and expiry; downloading comes with stage 2a, which the note says. Expired: only that. */
@Composable
private fun PendingBubble(message: Message, shape: Shape, maxWidth: Dp, container: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val pending = message.pending ?: return
    val expired = pending.expiry?.let { it < System.currentTimeMillis() } == true
    Surface(shape = shape, color = container, modifier = modifier.widthIn(max = maxWidth).clip(shape)) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(if (expired) R.string.title_expired else R.string.title_not_downloaded), style = MaterialTheme.typography.titleSmall)
                pending.size?.let { Text(stringResource(R.string.label_mms_size, Formatter.formatShortFileSize(context, it)), style = MaterialTheme.typography.bodyMedium) }
                if (!expired) {
                    pending.expiry?.let { Text(stringResource(R.string.label_expires, dateTime(it)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text(stringResource(R.string.msg_downloads_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** The time, and for one's own message its state (SPEC §5.3.4): quiet when all went well (`done`, `done_all`), words only when something needs attention. */
@Composable
private fun MetaLine(message: Message, stillNoService: Boolean, modifier: Modifier = Modifier) {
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
            MessageBox.OUTBOX -> {
                CircularProgressIndicator(Modifier.size(12.dp), color = colors.onSurfaceVariant, strokeWidth = 1.5.dp)
                Text(stringResource(R.string.label_sending), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            // A tap sends it at once (the bubble's tap, as for a failed SMS)
            // A retry asked for that found no service again: said in the error color for a moment
            MessageBox.QUEUED -> if (stillNoService) {
                Text(stringResource(R.string.msg_still_no_service), style = MaterialTheme.typography.labelSmall, color = colors.error)
            } else {
                Text(stringResource(if (message.transport == Transport.SMS) R.string.msg_waiting_retry else R.string.label_waiting_service), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            MessageBox.FAILED -> {
                StateIcon(R.drawable.ic_error, null, colors.error)
                // An SMS is tried again by a tap on its bubble (SPEC §5.3.4); an MMS with stage 2b
                Text(stringResource(if (message.transport == Transport.SMS) R.string.msg_not_sent_retry else R.string.label_not_sent), style = MaterialTheme.typography.labelSmall, color = colors.error)
            }
            else -> Unit
        }
    }
}

@Composable
private fun StateIcon(@DrawableRes icon: Int, description: String?, tint: Color) {
    Icon(painterResource(icon), contentDescription = description, tint = tint, modifier = Modifier.size(14.dp))
}
