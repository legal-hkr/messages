package sh.hnet.messages.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import sh.hnet.messages.BuildConfig
import sh.hnet.messages.R
import sh.hnet.messages.phone.Access
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsLinkRow
import sh.hnet.messages.ui.components.SettingsNavigationRow
import sh.hnet.messages.ui.components.SettingsPage

/**
 * The Settings root (opened from the list's app menu, so with Back), grouped as the family's (handoff review, 29 Nov 2026): the app's own group (Sending, MMS, Display, Notifications, Blocking, Wireless emergency alerts), then App (the default messaging app as Dialer's Default phone app row, Language) and Data (Backup, Reset) with headers, then About on its own.
 */
@Composable
fun SettingsRootScreen(onBack: () -> Unit, onOpenSending: () -> Unit, onOpenMms: () -> Unit, onOpenAppearance: () -> Unit, onOpenNotifications: () -> Unit, onOpenBlocking: () -> Unit, onOpenLanguage: () -> Unit, onOpenBackup: () -> Unit, onOpenReset: () -> Unit, onOpenAbout: () -> Unit) {
    val context = LocalContext.current
    val version = BuildConfig.VERSION_NAME.removePrefix("v")
    val language = appLanguages.firstOrNull { it.tag == currentLanguageTag(context) } ?: appLanguages.first()
    // Read again on every return: the default may have been changed on the system's page
    var defaultApp by remember { mutableStateOf(Access.defaultSmsLabel(context)) }
    LifecycleResumeEffect(Unit) {
        defaultApp = Access.defaultSmsLabel(context)
        onPauseOrDispose { }
    }
    val alerts = remember { emergencyAlerts(context) }
    SettingsPage(title = stringResource(R.string.title_settings), onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_send, stringResource(R.string.title_sending), stringResource(R.string.desc_sending), onClick = onOpenSending)
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_photo, stringResource(R.string.title_mms), stringResource(R.string.desc_mms), onClick = onOpenMms)
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_palette, stringResource(R.string.title_display), stringResource(R.string.desc_display), onClick = onOpenAppearance)
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_notifications, stringResource(R.string.title_notifications), stringResource(R.string.desc_notifications_settings), onClick = onOpenNotifications)
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_block, stringResource(R.string.title_blocking), stringResource(R.string.desc_blocking), onClick = onOpenBlocking)
            }
            // Wireless emergency alerts: the system's own app and its settings (cell broadcasts are out of this app's reach), only where the phone has it
            alerts?.let { intent ->
                row { shapes ->
                    SettingsLinkRow(shapes, R.drawable.ic_emergency_heat, stringResource(R.string.label_emergency_alerts), stringResource(R.string.desc_emergency_alerts)) {
                        runCatching { context.startActivity(intent) }
                    }
                }
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_app)) {
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_sms, stringResource(R.string.label_default_sms_app), defaultApp ?: stringResource(R.string.label_none), onClick = { Access.openDefaultApps(context) })
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_translate, stringResource(R.string.title_settings_language), stringResource(language.name), onClick = onOpenLanguage)
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_data)) {
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_settings_backup_restore, stringResource(R.string.title_backup), stringResource(R.string.desc_backup_row), onClick = onOpenBackup)
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_restart_alt, stringResource(R.string.title_settings_reset), stringResource(R.string.desc_settings_reset_row), onClick = onOpenReset)
            }
        }
        SettingsGroup {
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_info, stringResource(R.string.title_settings_about), stringResource(R.string.label_version_value, version), onClick = onOpenAbout)
            }
        }
    }
}

/** The system's wireless emergency alerts settings (the cell broadcast app: AOSP's module, its platform build, or Google's), or null when the phone has none of them. */
private fun emergencyAlerts(context: android.content.Context): android.content.Intent? =
    listOf("com.android.cellbroadcastreceiver.module", "com.google.android.cellbroadcastreceiver", "com.android.cellbroadcastreceiver")
        .map { android.content.Intent().setClassName(it, "com.android.cellbroadcastreceiver.CellBroadcastSettings") }
        .firstOrNull { intent -> runCatching { context.packageManager.resolveActivity(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0)) != null }.getOrDefault(false) }
