@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.conversation

import sh.hnet.messages.ui.blocking.rememberBlockTargets
import sh.hnet.messages.ui.blocking.label
import sh.hnet.messages.ui.components.LocalMessageScope
import androidx.compose.ui.platform.LocalResources
import sh.hnet.messages.MessagesApplication
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.ConversationFlags
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.ui.components.AddressAvatar
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.DestructiveButton
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsLinkRow
import sh.hnet.messages.ui.components.SettingsNavigationRow
import sh.hnet.messages.ui.components.SettingsNote
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.components.dateTime
import sh.hnet.messages.ui.components.formatAddress
import sh.hnet.messages.ui.components.settingsRowColors
import sh.hnet.messages.ui.list.MuteMenu

/**
 * A conversation's details (SPEC §5.3.7a, §5.6, boards 04 and 09), as stage 1a shows them: the avatar, the name and the number with its type, Call and Contact as icon-only pills (Dialer's and Contacts' quick actions), the notification settings; a group's members. Mute, the SIM, Media and files, Archive, Block and Delete join with their stages. Shares the conversation's state (its participants and their contacts).
 */
@Composable
fun DetailsScreen(model: ConversationViewModel, onBack: () -> Unit, onMessageNumber: (String) -> Unit, onOpenSendingSettings: () -> Unit, onLeave: (String, (() -> Unit)?) -> Unit, onDelete: (Set<String>, String) -> Unit, onMedia: () -> Unit = {}) {
    val sim by model.sim.collectAsStateWithLifecycle()
    val flags by model.flags.collectAsStateWithLifecycle()
    val archivedNow by model.archived.collectAsStateWithLifecycle()
    var choosingMute by rememberSaveable { mutableStateOf(false) }
    val archivedOne = stringResource(R.string.msg_archived, 1)
    val deletedConversation = stringResource(R.string.msg_conversation_deleted)
    var choosingSim by rememberSaveable { mutableStateOf(false) }
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lastFirst = LocalLastFirst.current
    val snackbars = LocalSnackbars.current
    val scope = rememberCoroutineScope()
    val noApp = stringResource(R.string.msg_no_app_for_link)
    val tell: (Boolean) -> Unit = { opened -> if (!opened) scope.launch { snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) } }
    val app = context.applicationContext as MessagesApplication
    val resources = LocalResources.current
    val messageScope = LocalMessageScope.current
    val blockTargets = rememberBlockTargets(listOfNotNull(state.addresses.singleOrNull()))
    SettingsPage(title = stringResource(R.string.title_details), onBack = onBack) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ConversationAvatar(state.addresses, state.people, 96.dp)
            Text(conversationTitle(context, state.addresses, state.people, lastFirst), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            val single = state.addresses.singleOrNull()
            when {
                state.group -> Text(stringResource(R.string.label_group_mms, state.addresses.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                single != null && state.people[single] != null -> {
                    val person = state.people.getValue(single)
                    val number = listOfNotNull(person.numberLabel, formatAddress(context, single)).joinToString(", ")
                    Text(number, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val single = state.addresses.singleOrNull()
        if (single != null && Addresses.canReply(single)) {
            val person = state.people[single]
            val actions = buildList {
                if (Addresses.canCall(single)) add(PillAction(R.drawable.ic_call, R.string.button_call) { tell(Intents.dial(context, single)) })
                if (person != null) {
                    add(PillAction(R.drawable.ic_person, R.string.label_open_contact) { tell(Intents.openContact(context, person.uri)) })
                } else {
                    add(PillAction(R.drawable.ic_person_add, R.string.label_add_contact) { tell(Intents.addContact(context, single)) })
                }
            }
            Pills(actions)
        }
        SettingsGroup {
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_notifications, stringResource(R.string.label_notifications)) {
                    tell(runCatching { context.startActivity(conversationNotificationSettings(context, model.threadNow())) }.isSuccess)
                }
            }
            // Media and files (SPEC §5.3.7a, §5.6)
            row { shapes -> SettingsNavigationRow(shapes, R.drawable.ic_photo_library, stringResource(R.string.menu_media), onClick = onMedia) }
            // Mute (SPEC §5.3.7a, §5.10): its state, and the times in the family's menu under the row
            row { shapes ->
                val muted = flags?.muted() == true
                val until = flags?.mutedUntil
                val state = when {
                    !muted || until == null -> stringResource(R.string.label_not_muted)
                    until == ConversationFlags.FOREVER -> stringResource(R.string.label_muted)
                    else -> stringResource(R.string.label_muted_until, dateTime(until))
                }
                Box {
                    SettingsNavigationRow(shapes, R.drawable.ic_notifications_off, stringResource(R.string.tooltip_mute), state) { if (muted) model.mute(null) else choosingMute = true }
                    MuteMenu(expanded = choosingMute, onDismiss = { choosingMute = false }, onChoose = { time ->
                        choosingMute = false
                        model.mute(time)
                    })
                }
            }
            // Two SIMs: the conversation's, chosen here as above Send (SPEC §5.3.7a)
            if (sim.shown) {
                row { shapes ->
                    // The same menu as the top bar's SIM part (SPEC-sim-and-composer §4), under the row
                    Box {
                        SettingsNavigationRow(shapes, R.drawable.ic_sim_card, stringResource(R.string.label_sim), sim.current?.name ?: stringResource(R.string.label_choose_sim)) { choosingSim = true }
                        SimMenu(
                            expanded = choosingSim,
                            sim = sim,
                            onChoose = {
                                choosingSim = false
                                model.chooseSim(it)
                            },
                            onOpenDefault = {
                                choosingSim = false
                                onOpenSendingSettings()
                            },
                            onDismiss = { choosingSim = false },
                        )
                    }
                }
            }
        }
        if (state.group) {
            SettingsGroup(stringResource(R.string.title_people)) {
                state.addresses.forEach { address ->
                    row { shapes -> Member(shapes, address, state.people[address], lastFirst, onMessage = { onMessageNumber(address) }, onCall = { tell(Intents.dial(context, address)) }) }
                }
            }
            SettingsNote(stringResource(R.string.msg_group_cant_leave))
        }
        // Archive and Delete at the end (SPEC §5.3.7a): both leave for the list, which says so with Undo
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val archived = archivedNow
            OutlinedButton(
                onClick = {
                    val undoArchive = model.archive(!archived)
                    if (!archived) onLeave(archivedOne, undoArchive)
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Icon(painterResource(if (archived) R.drawable.ic_unarchive else R.drawable.ic_archive), contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(if (archived) R.string.tooltip_unarchive else R.string.tooltip_archive), modifier = Modifier.padding(start = 8.dp))
            }
            // Block or Unblock (SPEC §5.11) a one-to-one conversation's number or sender name; the conversation stays (the owner, 1 Dec 2026)
            blockTargets?.let { targets ->
                OutlinedButton(onClick = { targets.toggle(app.blocked, resources, snackbars, messageScope) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(painterResource(R.drawable.ic_block), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(targets.label()), modifier = Modifier.padding(start = 8.dp))
                }
            }
            DestructiveButton(stringResource(R.string.menu_delete_conversation), R.drawable.ic_delete, onClick = {
                onLeave("", null)
                onDelete(setOf(model.deleteKey()), deletedConversation)
            })
        }
    }
}

private class PillAction(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val onClick: () -> Unit)

/** Icon-only tonal pills of equal width, 56 dp high, 8 dp apart, the name in a tooltip (Dialer's and Contacts' quick actions; the owner, 29 Nov 2026). */
@Composable
private fun Pills(actions: List<PillAction>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.forEach { action ->
            val label = stringResource(action.label)
            Box(Modifier.weight(1f)) {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                    tooltip = { PlainTooltip { Text(label) } },
                    state = rememberTooltipState(),
                ) {
                    FilledTonalButton(
                        onClick = action.onClick,
                        shapes = ButtonDefaults.shapes(shape = CircleShape, pressedShape = RoundedCornerShape(16.dp)),
                        modifier = Modifier.fillMaxWidth().height(56.dp).semantics { contentDescription = label },
                    ) {
                        Icon(painterResource(action.icon), contentDescription = null)
                    }
                }
            }
        }
    }
}

/** A group's member (SPEC §5.6): avatar, name, number; Message and Call. */
@Composable
private fun Member(shapes: ListItemShapes, address: String, person: Person?, lastFirst: Boolean, onMessage: () -> Unit, onCall: () -> Unit) {
    val context = LocalContext.current
    SegmentedListItem(
        shapes = shapes,
        colors = settingsRowColors(),
        leadingContent = { AddressAvatar(address, person, 40.dp) },
        supportingContent = person?.let { { Text(formatAddress(context, address)) } },
        trailingContent = {
            Row {
                TooltipIconButton(R.drawable.ic_sms, stringResource(R.string.menu_message), onMessage)
                if (Addresses.canCall(address)) TooltipIconButton(R.drawable.ic_call, stringResource(R.string.button_call), onCall)
            }
        },
    ) {
        Text(person?.shownName(lastFirst) ?: formatAddress(context, address))
    }
}
