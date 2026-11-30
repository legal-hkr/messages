package sh.hnet.messages.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.telecom.TelecomManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.SendingSettings
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsLinkRow
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.SettingsSwitchRow

/**
 * Settings › Sending (SPEC §5.17.1, board 15): delivery reports, the part counter, sending without Polish letters (the SPEC's Polish letters hint dropped: the counter tells the parts – owner, 30 Nov 2026), and the system's quick responses to calls. The default SIM (two SIMs) and the group mode come with their stages.
 */
@Composable
fun SendingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val settings by app.preferences.sending.collectAsStateWithLifecycle(SendingSettings())
    val scope = rememberCoroutineScope()
    SettingsPage(title = stringResource(R.string.title_sending), onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_done_all, stringResource(R.string.label_delivery_reports), settings.deliveryReports, { scope.launch { app.preferences.setDeliveryReports(it) } }, stringResource(R.string.desc_delivery_reports))
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_timelapse, stringResource(R.string.label_part_counter), settings.partCounter, { scope.launch { app.preferences.setPartCounter(it) } }, stringResource(R.string.desc_part_counter))
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_translate, stringResource(R.string.label_send_without_polish), settings.withoutPolish, { scope.launch { app.preferences.setWithoutPolish(it) } }, stringResource(R.string.desc_send_without_polish))
            }
        }
        SettingsGroup {
            row { shapes ->
                SettingsLinkRow(shapes, R.drawable.ic_call, stringResource(R.string.label_quick_responses)) {
                    try {
                        context.startActivity(Intent(TelecomManager.ACTION_SHOW_RESPOND_VIA_SMS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: ActivityNotFoundException) {
                        // The phone app has no such page
                    }
                }
            }
        }
    }
}
