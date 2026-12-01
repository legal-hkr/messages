@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.blocking

import android.telephony.PhoneNumberUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.BlockedEntry
import sh.hnet.messages.data.BlockedState
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.phone.Region
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.DialogConfirmButton
import sh.hnet.messages.ui.components.DialogDismissButton
import sh.hnet.messages.ui.components.LazySettingsPage
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalMessageScope
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.MAIN_ACTION_CLEARANCE
import sh.hnet.messages.ui.components.MainActionButton
import sh.hnet.messages.ui.components.ProblemCard
import sh.hnet.messages.ui.components.SETTINGS_ROW_GAP
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsNavigationRow
import sh.hnet.messages.ui.components.SettingsNote
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.mainActionPlace
import sh.hnet.messages.ui.components.formatAddress
import sh.hnet.messages.ui.components.groupShapes
import sh.hnet.messages.ui.components.settingsRowColors
import sh.hnet.messages.ui.welcome.rememberAccess
import sh.hnet.messages.ui.welcome.rememberRoleAsk

/**
 * Settings › Blocking (SPEC §5.11, board 12): the row to the system's blocked numbers with their count, as Dialer's ("Numbers: 5", the list shared with it said under the row); then the app's own rules ([RulesSection]). Without the role only the card asking for it.
 */
@Composable
fun BlockingScreen(onBack: () -> Unit, onOpenList: () -> Unit, onOpenPrefixes: () -> Unit, onOpenWords: () -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val access = rememberAccess()
    val askRole = rememberRoleAsk(access)
    val list by app.blocked.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        access.refresh()
        app.blocked.refresh()
        onPauseOrDispose { }
    }
    SettingsPage(title = stringResource(R.string.title_blocking), onBack = onBack) {
        if (!access.state.role) {
            ProblemCard(R.drawable.ic_sms, stringResource(R.string.title_not_default), stringResource(R.string.msg_blocking_needs_role), action = stringResource(R.string.button_set_default), onAction = askRole)
        } else {
            SettingsGroup {
                row { shapes ->
                    SettingsNavigationRow(shapes, R.drawable.ic_block, stringResource(R.string.title_blocked_numbers), (list as? BlockedState.Ready)?.let { stringResource(R.string.label_blocked_count, it.entries.size) }, onClick = onOpenList)
                }
            }
            SettingsNote(stringResource(R.string.msg_blocked_list_shared))
            RulesSection(access, onOpenPrefixes, onOpenWords)
        }
    }
}

/**
 * The system's blocked numbers (SPEC §5.11), Dialer's page: a row each – the contact's avatar and name, or the number in its international form (a sender name as it is) with its country when it is another country's – with Unblock at the end, at once with Undo; Add number at the bottom opens the dialog that blocks one. Empty: one sentence.
 */
@Composable
fun BlockedNumbersScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as MessagesApplication
    val snackbars = LocalSnackbars.current
    val messageScope = LocalMessageScope.current
    val access = rememberAccess()
    val askRole = rememberRoleAsk(access)
    val list by app.blocked.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        access.refresh()
        app.blocked.refresh()
        onPauseOrDispose { }
    }
    val lastFirst = LocalLastFirst.current
    val locale = LocalConfiguration.current.locales[0]
    // Names and countries worked out off the main thread (the contacts are read)
    val rows by produceState<List<BlockedRowData>?>(null, list, lastFirst, locale) {
        val entries = (list as? BlockedState.Ready)?.entries ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val region = Region.of(app)
            entries.map { entry ->
                val person = app.people.of(entry.number)
                // The international form whenever the system has one (the owner, 1 Dec 2026: the standard here, however the number was typed); a sender name as it is
                val number = entry.e164.ifEmpty { entry.number }
                val shown = formatAddress(app, number)
                // The country only for another country's number, as under a conversation's name (SPEC §5.3.1)
                val country = if (PhoneNumbers.isForeign(number, region)) PhoneNumbers.countryName(number, region, locale) else null
                BlockedRowData(entry, person, person?.shownName(lastFirst) ?: shown, if (person != null) shown else country)
            }
        }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    val ready = list is BlockedState.Ready
    Box(Modifier.fillMaxSize()) {
        // Lazy: a list brought over from another app may hold hundreds of numbers
        LazySettingsPage(title = stringResource(R.string.title_blocked_numbers), onBack = onBack, state = rememberLazyListState()) {
            val empty: @Composable () -> Unit = {
                Text(
                    stringResource(R.string.msg_empty_blocked_numbers),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
            }
            val shown = rows.orEmpty()
            when {
                // Without the role the card; with it but no list (a user that can't block, the provider failing) nothing to show
                list is BlockedState.NoAccess -> item(key = "access") {
                    if (!access.state.role) {
                        ProblemCard(R.drawable.ic_sms, stringResource(R.string.title_not_default), stringResource(R.string.msg_blocking_needs_role), action = stringResource(R.string.button_set_default), onAction = askRole)
                    } else {
                        empty()
                    }
                }
                rows == null -> {}
                shown.isEmpty() -> item(key = "empty") { empty() }
                else -> {
                    itemsIndexed(shown, key = { _, row -> row.entry.id }) { i, row ->
                        Box(Modifier.padding(bottom = if (i < shown.lastIndex) SETTINGS_ROW_GAP else 0.dp)) {
                            BlockedRow(row, i, shown.size) { unblockWithUndo(app.blocked, listOf(row.entry), resources, snackbars, messageScope) }
                        }
                    }
                    // Room for the button over the last row
                    item(key = "fab") { Spacer(Modifier.height(MAIN_ACTION_CLEARANCE)) }
                }
            }
        }
        if (ready) {
            MainActionButton(R.drawable.ic_add, stringResource(R.string.button_add_number), onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomCenter).mainActionPlace())
        }
    }
    if (adding) AddNumberDialog(onDismiss = { adding = false })
}

private class BlockedRowData(val entry: BlockedEntry, val person: Person?, val name: String, val second: String?)

@Composable
private fun BlockedRow(row: BlockedRowData, index: Int, count: Int, onUnblock: () -> Unit) {
    SegmentedListItem(
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { ConversationAvatar(listOf(row.entry.number), listOfNotNull(row.person?.let { row.entry.number to it }).toMap(), 40.dp) },
        supportingContent = row.second?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_unblock), onUnblock) },
    ) {
        Text(row.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Block a number (SPEC §5.11), Dialer's dialog: the number in a field with the phone keyboard, what blocking means, Cancel and Block. An empty field, a code or a number already on the list says so in the field. Sender names are blocked from their conversation, where their exact spelling is known.
 */
@Composable
private fun AddNumberDialog(onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val scope = rememberCoroutineScope()
    var number by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_block_number_dialog)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = number,
                    onValueChange = {
                        number = it
                        error = null
                    },
                    label = { Text(stringResource(R.string.hint_phone_number)) },
                    singleLine = true,
                    isError = error != null,
                    supportingText = error?.let { { Text(stringResource(it)) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Text(stringResource(R.string.msg_block_number_dialog))
            }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = {
            DialogConfirmButton(enabled = !busy, onClick = {
                // Codes (* and #) are no number to block; the rest as the system stores it (digits, a leading +, letters as their keys)
                val raw = number.trim()
                val typed = PhoneNumberUtils.normalizeNumber(raw)
                if (typed.none { it.isDigit() } || raw.any { it == '*' || it == '#' }) {
                    error = R.string.error_enter_number
                    return@DialogConfirmButton
                }
                // As typed: `block` gives the system the number's E.164 too, read where the app reads it, so both a national and an international sender match (owner's test: a number stored only in its international form missed the national "600111222")
                val stored = typed
                busy = true
                scope.launch {
                    // Off the main thread (review): the telephony service is asked
                    if (withContext(Dispatchers.IO) { app.blocked.isEmergency(typed) }) {
                        busy = false
                        error = R.string.error_emergency_number
                        return@launch
                    }
                    val result = app.blocked.block(listOf(stored))
                    busy = false
                    when {
                        result.added.isNotEmpty() -> onDismiss()
                        result.already > 0 -> error = R.string.error_already_blocked
                        result.emergency > 0 -> error = R.string.error_emergency_number
                        else -> error = R.string.msg_block_failed
                    }
                }
            }) { Text(stringResource(R.string.button_block)) }
        },
    )
}
