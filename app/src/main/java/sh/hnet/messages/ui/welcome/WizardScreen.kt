@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.welcome

import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.selection.selectableGroup
import sh.hnet.messages.ui.settings.rememberRestoreAction
import sh.hnet.messages.ui.components.SettingsRadioRow
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.hnet.messages.R
import sh.hnet.messages.ui.components.AppLogo
import sh.hnet.messages.ui.components.FormPage
import sh.hnet.messages.ui.components.RowIcon
import sh.hnet.messages.ui.components.groupShapes
import sh.hnet.messages.ui.components.settingsRowColors

private enum class Step { ACCESS, BACKUP }

/**
 * The first run, Dialer's wizard for the SMS role (handoff review, 29 Nov 2026): Access with the app's mark and name, what it is, and the row of the default messaging app – done, or its button – then the family's backup question (start fresh or restore, LOGIKA §14). Next is always enabled (without the role the app shows its card instead of the conversations). The role brings the contacts and notifications with it (LOGIKA §2); their rows show only when one is missing all the same. Everything already given at the start skips the access step. Lies over the app until it is done.
 */
@Composable
fun WizardScreen(snackbars: SnackbarHostState, messageScope: CoroutineScope, onDone: () -> Unit) {
    val access = rememberAccess()
    val startedWithAccess = rememberSaveable { access.state.let { it.role && it.contacts && it.notifications } }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val steps = buildList {
        if (!startedWithAccess) add(Step.ACCESS)
        add(Step.BACKUP)
    }
    val step = steps.getOrElse(index) { steps.last() }
    val next: () -> Unit = { if (index >= steps.lastIndex) onDone() else index++ }
    val label = stringResource(R.string.label_step, index + 1, steps.size)
    when (step) {
        Step.ACCESS -> AccessStep(label, onNext = next)
        Step.BACKUP -> BackupStep(label, snackbars, messageScope, onNext = next)
    }
}

/** A step's frame: the app's mark, "Step n of 2", the title and its paragraph, then the step's own content. */
@Composable
private fun WizardStep(step: String, title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    FormPage(title = null, confirmLabel = confirmLabel, onConfirm = onConfirm, contentSpacing = 0.dp) {
        Spacer(Modifier.height(16.dp))
        AppLogo(titleInset = TITLE_INSET)
        Text(step, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = TITLE_INSET))
        Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 4.dp).semantics { heading() })
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 12.dp, bottom = 20.dp))
        content()
    }
}

/** Step 1: what the app is, and a row for each access. */
@Composable
private fun AccessStep(step: String, onNext: () -> Unit) {
    val access = rememberAccess()
    val state = access.state
    val askRole = rememberRoleAsk(access)
    val askNotifications = rememberNotificationsAsk(access)
    val (mayAskContacts, askContacts) = rememberContactsAsk(access)
    val contactsRow = state.role && !state.contacts
    val notificationsRow = state.role && !state.notifications
    val rows = 1 + (if (contactsRow) 1 else 0) + (if (notificationsRow) 1 else 0)
    WizardStep(step, stringResource(R.string.app_name), stringResource(R.string.msg_welcome), stringResource(R.string.button_next), onNext) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            var index = 0
            AccessRow(
                index++,
                rows,
                R.drawable.ic_sms,
                stringResource(R.string.label_default_sms_app),
                stringResource(if (!state.role && state.roleRefused) R.string.desc_default_sms_app_refused else R.string.desc_default_sms_app),
                done = state.role,
                action = stringResource(R.string.button_set),
                onAction = askRole,
            )
            if (contactsRow) {
                AccessRow(index++, rows, R.drawable.ic_person, stringResource(R.string.label_contacts), stringResource(R.string.desc_contacts), done = false, action = stringResource(if (mayAskContacts) R.string.button_allow else R.string.button_open_app_settings), onAction = askContacts)
            }
            if (notificationsRow) {
                AccessRow(index, rows, R.drawable.ic_notifications, stringResource(R.string.label_notifications), stringResource(R.string.desc_notifications), done = false, action = stringResource(R.string.button_allow), onAction = askNotifications)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Step 2 (the family's question, LOGIKA §14): start fresh or restore a backup, and Start, which acts on the choice. */
@Composable
private fun BackupStep(step: String, snackbars: SnackbarHostState, messageScope: CoroutineScope, onNext: () -> Unit) {
    var restore by rememberSaveable { mutableStateOf(false) }
    val restoreAction = rememberRestoreAction(snackbars, messageScope, onRestored = onNext)
    WizardStep(step, stringResource(R.string.title_backup), stringResource(R.string.msg_wizard_backup), stringResource(R.string.button_start), onConfirm = { if (restore) restoreAction.pick() else onNext() }) {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SettingsRadioRow(groupShapes(0, 2), stringResource(R.string.title_start_fresh), selected = !restore, onSelect = { restore = false }, supporting = stringResource(R.string.desc_start_fresh))
            SettingsRadioRow(groupShapes(1, 2), stringResource(R.string.title_restore_backup), selected = restore, onSelect = { restore = true }, supporting = stringResource(R.string.desc_restore_backup_wizard))
        }
    }
}

/** A segmented row of an access: its icon and what it is for (or what is missing), then a check when given, else its button. Dialer's. */
@Composable
private fun AccessRow(index: Int, count: Int, @DrawableRes icon: Int, title: String, supporting: String, done: Boolean, action: String, onAction: () -> Unit) {
    SegmentedListItem(
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { RowIcon(icon) },
        trailingContent = {
            if (done) {
                Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            } else {
                FilledTonalButton(onClick = onAction) { Text(action) }
            }
        },
        supportingContent = { Text(supporting) },
    ) {
        Text(title)
    }
}

/** Start inset of the title and texts, which the logo lines up with. */
private val TITLE_INSET = 8.dp
