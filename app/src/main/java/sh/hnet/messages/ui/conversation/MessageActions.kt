@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import sh.hnet.messages.sched.ScheduledMessages
import sh.hnet.messages.model.Codes
import android.content.ClipDescription
import android.os.PersistableBundle
import sh.hnet.messages.model.Reaction
import sh.hnet.messages.ui.components.AddressAvatar
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import sh.hnet.messages.share.Shared
import sh.hnet.messages.share.SharedItem
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.mms.MmsSendState
import sh.hnet.messages.model.Box
import sh.hnet.messages.model.Delivery
import sh.hnet.messages.model.Message
import sh.hnet.messages.model.SendFailure
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.Transport
import sh.hnet.messages.sms.SmsSender
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.dateTime
import sh.hnet.messages.ui.components.formatAddress
import sh.hnet.messages.ui.components.groupShapes
import sh.hnet.messages.ui.components.settingsRowColors

/** The selection's top bar (SPEC §5.3.6): Close, "Selected: 3" and, as in Contacts, Select all (again: none), on `surfaceContainer`. */
@Composable
fun SelectionBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onSelectAll: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.title_selected, count), maxLines = 1, modifier = Modifier.semantics { heading() }) },
        navigationIcon = { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_close_selection), onClose) },
        actions = {
            TooltipIconButton(
                R.drawable.ic_select_all,
                stringResource(R.string.content_description_select_all),
                onSelectAll,
                colors = if (allSelected) IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary) else IconButtonDefaults.iconButtonColors(),
            )
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    )
}

/**
 * The selection's actions in place of the composer (SPEC §5.3.6), as Contacts' floating toolbar: Copy text, Forward and Share (one message), Details (one message), Retry (one failed or waiting SMS), Delete last in the error color. With several messages only Copy and Delete act.
 */
@Composable
fun SelectionToolbar(selected: List<Message>, sendStates: Map<Long, MmsSendState>, onCopy: () -> Unit, onForward: () -> Unit, onShare: () -> Unit, onDetails: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier, onCopyCode: (String) -> Unit = {}) {
    val one = selected.singleOrNull()
    // One received message with a one-time code: Copy code (SPEC §5.3.6), before Delete
    val code = one?.takeIf { !it.own }?.let { Codes.find(it.text)?.code }
    HorizontalFloatingToolbar(
        expanded = true,
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainer),
        expandedShadowElevation = 3.dp,
        modifier = modifier,
    ) {
        TooltipIconButton(R.drawable.ic_content_copy, stringResource(R.string.menu_copy), onCopy, enabled = selected.any { it.text.isNotBlank() })
        // Forward (SPEC §5.3.6): one message's text and attachments to "Send to"
        TooltipIconButton(R.drawable.ic_forward, stringResource(R.string.tooltip_forward), onForward, enabled = one != null && (one.text.isNotBlank() || one.attachments.isNotEmpty()))
        TooltipIconButton(R.drawable.ic_share, stringResource(R.string.tooltip_share), onShare, enabled = one != null && one.text.isNotBlank())
        TooltipIconButton(R.drawable.ic_info, stringResource(R.string.title_details), onDetails, enabled = one != null)
        if (one != null && one.retryable(sendStates[one.id])) {
            TooltipIconButton(R.drawable.ic_refresh, stringResource(R.string.button_retry), onRetry)
        }
        code?.let { TooltipIconButton(R.drawable.ic_password, stringResource(R.string.button_copy_code), { onCopyCode(it) }) }
        TooltipIconButton(
            R.drawable.ic_delete,
            stringResource(R.string.button_delete),
            onDelete,
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
        )
    }
}

/** A message that can be sent again by hand: a failed or waiting SMS; a failed MMS of one's own, or one waiting for mobile data or for the carrier's server ([sendState], owner, 1 Dec 2026: as a waiting SMS). */
fun Message.retryable(sendState: MmsSendState?): Boolean = when (transport) {
    Transport.SMS -> box == Box.FAILED || box == Box.QUEUED
    Transport.MMS -> (box == Box.FAILED && pending == null) || (box == Box.OUTBOX && (sendState == MmsSendState.WAITING_FOR_DATA || sendState == MmsSendState.RETRYING))
}

/** [message] to forward (SPEC §5.3.6): its text and its attachments, read from the system's storage as this app's own MMS parts. */
fun forwarded(message: Message): Shared = Shared(message.text.takeIf { it.isNotBlank() }, message.attachments.map { SharedItem("content://mms/part/${it.id}", it.contentType, it.name) })

/** The texts of [messages] in time order, a blank line between them (SPEC §5.3.6: Copy of several). */
fun joinedText(messages: List<Message>): String = messages.sortedBy { it.date }.map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n")

fun copyClip(text: String): ClipData = ClipData.newPlainText(null, text)

/** A one-time code for the clipboard (SPEC §5.14): marked sensitive, so the system doesn't show it in its confirmation or the keyboard's suggestions. */
fun codeClip(code: String): ClipData = ClipData.newPlainText(null, code).apply {
    description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
}

/** The system's share sheet with the text (SPEC §5.3.6: Share). */
fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (_: ActivityNotFoundException) {
        // No app takes text: nothing to choose from
    }
}

/**
 * A message's details (SPEC §5.3.7) in a sheet: segmented key/value rows – type (SMS, SMS in Unicode, MMS), from or to, sent and received, the state with the failure's reason, the parts of an SMS; Retry for a failed or waiting SMS, and Copy.
 */
@Composable
fun MessageDetailsSheet(message: Message, addresses: List<String>, people: Map<String, Person>, sims: List<Sim>, sendState: MmsSendState?, meta: suspend (String) -> MessageMeta?, onRetry: () -> Unit, onCopy: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val info by produceState<MessageMeta?>(null, message.key) { value = meta(message.key) }
    // A scheduled message that went late (SPEC §5.13: the phone was off at its time)
    val late by produceState(false, message.key) { value = meta(ScheduledMessages.lateKey(message.key)) != null }
    val length = if (message.transport == Transport.SMS) SmsSender.length(message.text) else null
    fun name(address: String) = people[address]?.name?.let { "$it, ${formatAddress(context, address)}" } ?: formatAddress(context, address)
    val rows = buildList {
        add(
            stringResource(R.string.label_type) to when {
                message.transport == Transport.MMS -> stringResource(R.string.label_type_mms)
                length?.unicode == true -> stringResource(R.string.label_type_sms_unicode)
                else -> stringResource(R.string.label_type_sms)
            },
        )
        if (message.own) {
            add(stringResource(R.string.label_to) to addresses.joinToString("\n") { name(it) })
            // A message sent again: when it went last, not when it was written
            add(stringResource(R.string.label_sent_at) to dateTime(message.sent ?: message.date).let { if (late) stringResource(R.string.label_sent_late, it) else it })
        } else {
            add(stringResource(R.string.label_from) to name(message.sender ?: addresses.firstOrNull().orEmpty()))
            message.sent?.let { add(stringResource(R.string.label_sent_at) to dateTime(it)) }
            add(stringResource(R.string.label_received_at) to dateTime(message.date))
        }
        // The SIM it came or went on, with two SIMs only (SPEC §5.3.7)
        if (sims.size >= 2) sims.firstOrNull { it.subId == message.subId }?.let { add(stringResource(R.string.label_sim) to it.name) }
        stateText(message, sendState, info)?.let { add(stringResource(R.string.label_state) to it) }
        if (length != null) add(stringResource(R.string.label_parts) to stringResource(R.string.label_parts_value, length.parts, message.text.length))
        message.subject?.let { add(stringResource(R.string.label_subject) to it) }
    }
    val retryable = message.retryable(sendState)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.title_message_details), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                rows.forEachIndexed { index, (key, value) ->
                    SegmentedListItem(shapes = groupShapes(index, rows.size), colors = settingsRowColors(), supportingContent = { Text(value) }) {
                        Text(key)
                    }
                }
            }
            if (retryable) {
                Button(onClick = onRetry, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.button_retry), modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (message.text.isNotBlank()) {
                FilledTonalButton(onClick = onCopy, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(painterResource(R.drawable.ic_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.menu_copy), modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** The state row's words (SPEC §5.3.4): received; sending; sent, delivered or not; waiting for service; not sent, with the reason. */
@Composable
private fun stateText(message: Message, sendState: MmsSendState?, meta: MessageMeta?): String? = when (message.box) {
    Box.INBOX -> null
    Box.OUTBOX -> stringResource(
        when (sendState) {
            MmsSendState.WAITING_FOR_DATA -> R.string.label_waiting_data
            MmsSendState.RETRYING -> R.string.label_waiting_server
            else -> R.string.label_sending
        },
    )
    Box.SENT -> when (message.delivery) {
        Delivery.DELIVERED -> stringResource(R.string.label_delivered)
        Delivery.FAILED -> stringResource(R.string.label_not_delivered)
        else -> stringResource(R.string.label_sent)
    }
    // Airplane mode is worth naming; no service is what "waiting" already says
    Box.QUEUED -> stringResource(R.string.label_waiting_service) + (meta?.takeIf { it.failure == SendFailure.AIRPLANE.name }?.let { " (" + reason(it) + ")" } ?: "")
    Box.FAILED -> stringResource(R.string.label_not_sent) + (meta?.let { " (" + reason(it) + ")" } ?: "")
    Box.OTHER -> null
}

/** A failure's reason (SPEC §5.3.4). */
@Composable
private fun reason(meta: MessageMeta): String = when (runCatching { SendFailure.valueOf(meta.failure.orEmpty()) }.getOrNull()) {
    SendFailure.NO_SERVICE -> stringResource(R.string.reason_no_service)
    SendFailure.AIRPLANE -> stringResource(R.string.reason_airplane)
    SendFailure.REJECTED -> stringResource(R.string.reason_rejected, meta.code ?: 0)
    SendFailure.OTHER, null -> stringResource(R.string.reason_other, meta.code ?: 0)
}

/**
 * Reactions (SPEC §5.3.5): a row for each – the person's avatar and name, the message as it came, the emoji –, and the note that these came as messages from an iPhone or Google Messages.
 */
@Composable
fun ReactionsSheet(reactions: List<Reaction>, people: Map<String, Person>, lastFirst: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.title_reactions), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                reactions.forEachIndexed { index, reaction ->
                    val person = people[reaction.reactor]
                    SegmentedListItem(
                        shapes = groupShapes(index, reactions.size),
                        colors = settingsRowColors(),
                        leadingContent = { AddressAvatar(reaction.reactor, person, 40.dp) },
                        supportingContent = { Text(reaction.text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { Text(reaction.emoji, fontSize = 24.sp) },
                    ) {
                        Text(person?.shownName(lastFirst) ?: formatAddress(context, reaction.reactor), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Text(stringResource(R.string.msg_reaction_origin), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}
