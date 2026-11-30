package sh.hnet.messages.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.telecom.TelecomManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.SendingSettings
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.SimChoice
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsLinkRow
import sh.hnet.messages.ui.components.SettingsNavigationRow
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.SettingsSwitchRow
import sh.hnet.messages.ui.components.SingleChoiceDialog

/**
 * Settings › Sending (SPEC §5.17.1, board 15): delivery reports, the part counter, sending without Polish letters (the SPEC's Polish letters hint dropped: the counter tells the parts – owner, 30 Nov 2026), and the system's quick responses to calls. The default SIM (two SIMs) and the group mode come with their stages.
 */
@Composable
fun SendingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val settings by app.preferences.sending.collectAsStateWithLifecycle(SendingSettings())
    val scope = rememberCoroutineScope()
    // Two SIMs: the one new conversations send with (SPEC §5.17.1)
    val sims by app.simList.collectAsStateWithLifecycle(emptyList())
    var choosingSim by rememberSaveable { mutableStateOf(false) }
    val systemDefault = stringResource(R.string.label_sim_system_default)
    SettingsPage(title = stringResource(R.string.title_sending), onBack = onBack) {
        if (sims.size >= 2) {
            SettingsGroup {
                row { shapes ->
                    val chosen = SimChoice.resolve(settings.defaultSim, sims)
                    SettingsNavigationRow(shapes, R.drawable.ic_sim_card, stringResource(R.string.label_default_sim), stringResource(R.string.desc_default_sim, chosen?.name ?: systemDefault)) { choosingSim = true }
                }
            }
        }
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
    // Fewer than two SIMs meanwhile: the dialog goes for good (it doesn't come back by itself with the SIM)
    LaunchedEffect(sims.size) { if (sims.size < 2) choosingSim = false }
    if (choosingSim && sims.size >= 2) {
        val options: List<Sim?> = listOf(null) + sims
        // The choice is kept by its place in the list: a list that changed starts the dialog over
        key(sims) {
            SingleChoiceDialog(
                title = AnnotatedString(stringResource(R.string.label_default_sim)),
                options = options,
                initial = SimChoice.resolve(settings.defaultSim, sims),
                label = { it?.name ?: systemDefault },
                confirmLabel = stringResource(R.string.button_set),
                onConfirm = { sim ->
                    choosingSim = false
                    scope.launch { app.preferences.setDefaultSim(sim?.let(SimChoice::remember)) }
                },
                onDismiss = { choosingSim = false },
                description = stringResource(R.string.msg_default_sim),
            )
        }
    }
}
