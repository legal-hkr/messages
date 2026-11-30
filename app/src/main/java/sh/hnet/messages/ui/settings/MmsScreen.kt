package sh.hnet.messages.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.MmsSettings
import sh.hnet.messages.R
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.SettingsSwitchRow

/** Settings › MMS (SPEC §5.17.2): automatic download (on), and in roaming (off: data abroad can cost more). */
@Composable
fun MmsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val settings by app.preferences.mms.collectAsStateWithLifecycle(MmsSettings())
    val scope = rememberCoroutineScope()
    SettingsPage(title = stringResource(R.string.title_mms), onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_download, stringResource(R.string.label_mms_auto_download), settings.autoDownload, { scope.launch { app.preferences.setMmsAutoDownload(it) } }, stringResource(R.string.desc_mms_auto_download))
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_public, stringResource(R.string.label_mms_in_roaming), settings.inRoaming, { scope.launch { app.preferences.setMmsInRoaming(it) } }, stringResource(R.string.desc_mms_in_roaming), enabled = settings.autoDownload)
            }
        }
    }
}
