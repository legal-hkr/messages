package sh.hnet.messages.ui.settings

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsLinkRow
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.SettingsSwitchRow

/**
 * Settings › Notifications (SPEC §5.17.4): the system's pages – the app's notification channels, the conversations the system knows, the app's bubbles with their state as the system has it (owner, 2 Dec 2026: all, chosen or none; read on every return, set only there) –, then Copy code in notifications (on).
 */
@Composable
fun NotificationsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val scope = rememberCoroutineScope()
    val copyCode by app.preferences.copyCode.collectAsStateWithLifecycle(true)
    var bubbles by remember { mutableStateOf(bubbleSummary(context)) }
    LifecycleResumeEffect(Unit) {
        bubbles = bubbleSummary(context)
        onPauseOrDispose { }
    }
    SettingsPage(title = stringResource(R.string.title_notifications), onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_notifications, stringResource(R.string.label_notification_channels), stringResource(R.string.desc_notification_channels)) {
                    open(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
            }
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_forum, stringResource(R.string.label_conversations_settings), stringResource(R.string.desc_conversations_settings)) {
                    // The system's conversations page: exported by Settings under this action, not an SDK constant
                    open(context, Intent("android.settings.CONVERSATION_SETTINGS"))
                }
            }
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_bubble, stringResource(R.string.label_bubbles), stringResource(bubbles)) {
                    open(context, Intent(Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
            }
        }
        SettingsGroup {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_password, stringResource(R.string.label_copy_code_notifications), copyCode, { on -> scope.launch { app.preferences.setCopyCode(on) } }, stringResource(R.string.desc_copy_code_notifications))
            }
        }
    }
}

/** The app's bubbles as the system has them: off for the whole phone or the app, every conversation, or chosen ones. */
private fun bubbleSummary(context: Context): Int {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return R.string.label_bubbles_none
    if (!manager.areBubblesEnabled()) return R.string.label_bubbles_off_phone
    return when (manager.bubblePreference) {
        NotificationManager.BUBBLE_PREFERENCE_ALL -> R.string.label_bubbles_all
        NotificationManager.BUBBLE_PREFERENCE_SELECTED -> R.string.label_bubbles_selected
        else -> R.string.label_bubbles_none
    }
}

private fun open(context: Context, intent: Intent) {
    // A system without that page, or one that guards it: nothing to open (review)
    runCatching { context.startActivity(intent) }
}
