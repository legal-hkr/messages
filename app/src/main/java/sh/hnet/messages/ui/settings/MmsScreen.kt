package sh.hnet.messages.ui.settings

import android.telephony.SubscriptionManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.MmsSettings
import sh.hnet.messages.R
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.model.MmsLimits
import sh.hnet.messages.model.PictureSize
import sh.hnet.messages.model.VoiceQuality
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsNavigationRow
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.SettingsSwitchRow
import sh.hnet.messages.ui.components.SingleChoiceDialog

/** A voice notes quality as the row and the dialog name it. */
@Composable
private fun voiceLabel(quality: VoiceQuality): String = stringResource(if (quality == VoiceQuality.QUALITY) R.string.label_voice_quality_better else R.string.label_voice_compatible)

/**
 * Settings › MMS (SPEC §5.17.2): automatic download (on), and in roaming (off: data abroad can cost more); the size of sent pictures (owner, 1 Dec 2026: the best that fits by default, 1024 × 768, 800 × 600, or the compatibility mode – the carrier's box, its numbers shown from the default SIM's configuration), and how voice notes are recorded (owner, 1 Dec 2026: better quality – AAC – by default, or better compatibility – AMR-NB).
 */
@Composable
fun MmsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val settings by app.preferences.mms.collectAsStateWithLifecycle(MmsSettings())
    val scope = rememberCoroutineScope()
    var choosingSize by rememberSaveable { mutableStateOf(false) }
    var choosingVoice by rememberSaveable { mutableStateOf(false) }
    val limits by produceState(MmsLimits()) { value = withContext(Dispatchers.IO) { OutgoingFiles.limits(app, SubscriptionManager.getDefaultSmsSubscriptionId()) } }
    val sizeLabel: @Composable (PictureSize) -> String = { size ->
        when (size) {
            PictureSize.BEST -> stringResource(R.string.label_picture_size_best)
            PictureSize.COMPATIBLE -> PictureSize.COMPATIBLE.box(limits).let { (long, short) -> stringResource(R.string.label_picture_size_compatible, long, short) }
            else -> size.box(limits).let { (long, short) -> stringResource(R.string.label_picture_box, long, short) }
        }
    }
    SettingsPage(title = stringResource(R.string.title_mms), onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_download, stringResource(R.string.label_mms_auto_download), settings.autoDownload, { scope.launch { app.preferences.setMmsAutoDownload(it) } }, stringResource(R.string.desc_mms_auto_download))
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_public, stringResource(R.string.label_mms_in_roaming), settings.inRoaming, { scope.launch { app.preferences.setMmsInRoaming(it) } }, stringResource(R.string.desc_mms_in_roaming), enabled = settings.autoDownload)
            }
        }
        SettingsGroup {
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_photo, stringResource(R.string.label_picture_size), sizeLabel(settings.pictureSize)) { choosingSize = true }
            }
            row { shapes ->
                SettingsNavigationRow(shapes, R.drawable.ic_mic, stringResource(R.string.label_voice_quality), voiceLabel(settings.voiceQuality)) { choosingVoice = true }
            }
        }
    }
    if (choosingSize) {
        SingleChoiceDialog(
            title = AnnotatedString(stringResource(R.string.label_picture_size)),
            options = PictureSize.entries,
            initial = settings.pictureSize,
            label = sizeLabel,
            confirmLabel = stringResource(R.string.button_set),
            onConfirm = { size ->
                choosingSize = false
                scope.launch { app.preferences.setMmsPictureSize(size) }
            },
            onDismiss = { choosingSize = false },
            description = stringResource(R.string.msg_picture_size),
        )
    }
    if (choosingVoice) {
        SingleChoiceDialog(
            title = AnnotatedString(stringResource(R.string.label_voice_quality)),
            options = VoiceQuality.entries,
            initial = settings.voiceQuality,
            label = { voiceLabel(it) },
            confirmLabel = stringResource(R.string.button_set),
            onConfirm = { quality ->
                choosingVoice = false
                scope.launch { app.preferences.setMmsVoiceQuality(quality) }
            },
            onDismiss = { choosingVoice = false },
            description = stringResource(R.string.msg_voice_quality),
        )
    }
}
