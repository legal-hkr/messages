package sh.hnet.messages.ui.welcome

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.phone.Access
import sh.hnet.messages.ui.components.ProblemCard

/**
 * What the app has of the system right now (LOGIKA §2): the SMS role, and what the role brought but the user may have taken back since.
 *
 * @param roleRefused The role dialog was refused at least once
 */
data class AccessState(val role: Boolean, val notifications: Boolean, val contacts: Boolean, val roleRefused: Boolean)

/** [AccessState], read again by [refresh] (on every return: the user may have been to the system's settings). Dialer's, kept in step with it. */
class AccessHolder internal constructor(private val read: () -> AccessState) {
    var state by mutableStateOf(read())
        private set

    fun refresh() {
        state = read()
    }
}

@Composable
fun rememberAccess(): AccessHolder {
    val context = LocalContext.current
    val holder = remember(context) {
        AccessHolder { AccessState(Access.isDefaultSmsApp(context), Access.notificationsOn(context), Access.contactsGranted(context), Access.roleRefused(context)) }
    }
    LifecycleResumeEffect(holder) {
        holder.refresh()
        onPauseOrDispose { }
    }
    return holder
}

/**
 * Set as the default messaging app (Dialer's role request for the SMS role): the system's role dialog while it still shows it, then the system's Default apps page – at once when a request comes back without a dialog (the user ticked "Don't ask again" on an earlier one). One request at a time. The role grants every permission the app declares (LOGIKA §2); should one be missing all the same, it is asked right after.
 */
@Composable
fun rememberRoleAsk(access: AccessHolder): () -> Unit {
    val context = LocalContext.current
    // When the pending request went out (elapsed time); 0 with none
    var askedAt by rememberSaveable { mutableLongStateOf(0L) }
    val missing = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        (context.applicationContext as MessagesApplication).people.forget()
        access.refresh()
    }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val noDialog = SystemClock.elapsedRealtime() - askedAt < Access.NO_DIALOG_MS
        askedAt = 0L
        if (Access.isDefaultSmsApp(context)) {
            val ask = buildList {
                if (!Access.contactsGranted(context)) {
                    Access.markRequestedContacts(context)
                    add(Manifest.permission.READ_CONTACTS)
                }
                if (!Access.notificationsOn(context) && !Access.requestedNotifications(context)) {
                    Access.markRequestedNotifications(context)
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (ask.isNotEmpty()) missing.launch(ask.toTypedArray())
        } else {
            Access.markRoleRefused(context, noDialog)
            if (noDialog) Access.openDefaultApps(context)
        }
        access.refresh()
    }
    return {
        val request = Access.roleRequest(context)
        when {
            request == null -> Access.openDefaultApps(context)
            // A request whose answer never came (the process went meanwhile) doesn't block the next one for long
            askedAt == 0L || SystemClock.elapsedRealtime() - askedAt !in 0..PENDING_MS -> {
                askedAt = SystemClock.elapsedRealtime()
                role.launch(request)
            }
        }
    }
}

/** Allow notifications: the system's dialog while it still shows it, then the app's notification settings. */
@Composable
fun rememberNotificationsAsk(access: AccessHolder): () -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { access.refresh() }
    return {
        if (Access.mayAskNotifications(activity)) {
            Access.markRequestedNotifications(context)
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Access.openNotificationSettings(context)
        }
    }
}

/** Allow contacts: the system's dialog while it still shows it, then the app's page in the system's settings (Dialer's contacts card). */
@Composable
fun rememberContactsAsk(access: AccessHolder): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        (context.applicationContext as MessagesApplication).people.forget()
        access.refresh()
    }
    val mayAsk = Access.mayAskContacts(activity)
    return mayAsk to {
        if (Access.mayAskContacts(activity)) {
            Access.markRequestedContacts(context)
            launcher.launch(Manifest.permission.READ_CONTACTS)
        } else {
            Access.openAppPage(context)
        }
    }
}

/**
 * The access cards over the conversation list (SPEC §5.2.6), each with the one action that fixes it: not the default messaging app; with the role, notifications or contacts taken back in the system's settings.
 */
@Composable
fun AccessCards(access: AccessHolder, modifier: Modifier = Modifier) {
    val state = access.state
    val askRole = rememberRoleAsk(access)
    val askNotifications = rememberNotificationsAsk(access)
    val (mayAskContacts, askContacts) = rememberContactsAsk(access)
    if (state.role && state.notifications && state.contacts) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.role) {
            ProblemCard(R.drawable.ic_sms, stringResource(R.string.title_not_default), stringResource(R.string.msg_not_default), action = stringResource(R.string.button_set_default), onAction = askRole)
        } else {
            if (!state.notifications) {
                ProblemCard(R.drawable.ic_notifications_off, stringResource(R.string.title_notifications_off), stringResource(R.string.msg_notifications_off), action = stringResource(R.string.button_allow), onAction = askNotifications)
            }
            if (!state.contacts) {
                ProblemCard(
                    R.drawable.ic_person,
                    stringResource(R.string.title_no_contacts_access),
                    stringResource(R.string.msg_no_contacts_access),
                    action = stringResource(if (mayAskContacts) R.string.button_allow else R.string.button_open_app_settings),
                    onAction = askContacts,
                )
            }
        }
    }
}

/** How long a role request without an answer keeps another one from going out. */
private const val PENDING_MS = 60_000L
