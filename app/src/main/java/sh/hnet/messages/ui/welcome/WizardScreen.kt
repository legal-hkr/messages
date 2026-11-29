@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.welcome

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

/**
 * The first run, Dialer's wizard for the SMS role (handoff review, 29 Nov 2026): the app's mark and name, what it is, and the row of the default messaging app – done, or its button – then Next, always enabled (without the role the app shows its card instead of the conversations). The role brings the contacts and notifications with it (LOGIKA §2); their rows show only when one is missing all the same. The family's backup step comes with stage 4b. Lies over the app until it is done.
 */
@Composable
fun WizardScreen(onDone: () -> Unit) {
    val access = rememberAccess()
    val state = access.state
    val askRole = rememberRoleAsk(access)
    val askNotifications = rememberNotificationsAsk(access)
    val (mayAskContacts, askContacts) = rememberContactsAsk(access)
    val contactsRow = state.role && !state.contacts
    val notificationsRow = state.role && !state.notifications
    val rows = 1 + (if (contactsRow) 1 else 0) + (if (notificationsRow) 1 else 0)
    FormPage(title = null, confirmLabel = stringResource(R.string.button_next), onConfirm = onDone, contentSpacing = 0.dp) {
        Spacer(Modifier.height(16.dp))
        AppLogo(titleInset = TITLE_INSET)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(horizontal = TITLE_INSET).semantics { heading() })
        Text(
            stringResource(R.string.msg_welcome),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 12.dp, bottom = 20.dp),
        )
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
