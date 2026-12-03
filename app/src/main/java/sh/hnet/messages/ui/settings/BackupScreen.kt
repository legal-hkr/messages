@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.settings

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.core.text.htmlEncode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.backup.BackupCheck
import sh.hnet.messages.backup.BackupManager
import sh.hnet.messages.ui.components.ConfirmDestructiveDialog
import sh.hnet.messages.ui.components.ErrorDetails
import sh.hnet.messages.ui.components.ErrorDetailsDialog
import sh.hnet.messages.ui.components.RowIcon
import sh.hnet.messages.ui.components.SettingsDescription
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsNote
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.boldNamesResource
import sh.hnet.messages.ui.components.reportFailure
import sh.hnet.messages.ui.components.settingsRowColors

/** The picker's types for a backup: JSON plus what files often arrive as. */
private val BACKUP_MIME_TYPES = arrayOf("application/json", "application/octet-stream", "text/plain")

/** "messages_backup_20261129_142005.json", as the family names its backups. */
private fun backupFileName(): String = "messages_backup_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.json"

/** "16 Nov 2026, 14:20" in the app's language. */
private fun backupDate(context: Context, millis: Long): String = DateUtils.formatDateTime(
    context, millis,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME,
)

/** A backup's ISO date as [backupDate], or as written when it can't be read. */
private fun backupDate(context: Context, iso: String): String = runCatching { backupDate(context, Instant.parse(iso).toEpochMilli()) }.getOrDefault(iso)

/**
 * Restoring from a file (LOGIKA §14, Dialer's), wherever it starts – Settings › Backup or the first-run wizard: the picker, the check of the picked file, the confirmation with what the file brings, then the restore. Errors come as a snackbar with Show; what needs the SMS role or couldn't be added as a snackbar of its own.
 */
class RestoreAction internal constructor(val pick: () -> Unit)

@Composable
fun rememberRestoreAction(snackbars: SnackbarHostState, messageScope: CoroutineScope, onRestored: () -> Unit = {}): RestoreAction {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    // The picked file is kept, not what was read from it: a recreated screen reads it again and asks again
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pending by remember { mutableStateOf<BackupManager.Picked?>(null) }
    var errorShown by rememberSaveable(stateSaver = ErrorDetails.saver) { mutableStateOf(null) }
    val notOurs = stringResource(R.string.error_backup_not_ours)
    val newer = stringResource(R.string.error_backup_newer)
    val unreadable = stringResource(R.string.error_backup_unreadable)
    val restored = stringResource(R.string.msg_restored)
    val noRole = stringResource(R.string.error_restore_no_role)
    val someFailed = stringResource(R.string.error_restore_some)
    val failed = stringResource(R.string.error_restore_failed)
    val show = stringResource(R.string.button_show)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        messageScope.launch {
            val picked = app.backup.read(uri)
            val name = picked.fileName.htmlEncode()
            when (val check = picked.check) {
                is BackupCheck.Valid -> {
                    pending = picked
                    pendingUri = uri
                }
                null -> messageScope.reportFailure(snackbars, AnnotatedString.fromHtml(unreadable.format(name)).text, picked.details.orEmpty(), show) { errorShown = it }
                is BackupCheck.NotOurs -> messageScope.reportFailure(snackbars, AnnotatedString.fromHtml(notOurs.format(name)).text, check.details, show) { errorShown = it }
                is BackupCheck.Newer -> messageScope.reportFailure(snackbars, newer, "formatVersion ${check.formatVersion}", show) { errorShown = it }
            }
        }
    }

    LaunchedEffect(pendingUri) {
        val uri = pendingUri ?: return@LaunchedEffect
        if (pending != null) return@LaunchedEffect
        val picked = app.backup.read(uri)
        // Gone or changed since: nothing to ask
        if (picked.check is BackupCheck.Valid) pending = picked else pendingUri = null
    }

    pending?.let { picked ->
        val backup = (picked.check as BackupCheck.Valid).backup
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_settings_backup_restore,
            title = AnnotatedString(stringResource(R.string.title_restore_confirm)),
            confirmLabel = stringResource(R.string.button_restore),
            onConfirm = {
                pending = null
                pendingUri = null
                messageScope.launch {
                    val result = app.backup.restore(backup)
                    // Nothing written (the settings couldn't be saved): the wizard stays on its step to try again
                    if (result != BackupManager.Restored.FAILED) onRestored()
                    snackbars.currentSnackbarData?.dismiss()
                    val message = when (result) {
                        BackupManager.Restored.DONE -> restored
                        BackupManager.Restored.NO_ROLE -> noRole
                        BackupManager.Restored.SOME_FAILED -> someFailed
                        BackupManager.Restored.FAILED -> failed
                    }
                    snackbars.showSnackbar(message, duration = SnackbarDuration.Short)
                }
            },
            onDismiss = {
                pending = null
                pendingUri = null
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(boldNamesResource(R.string.msg_restore_from, picked.fileName, backupDate(context, backup.createdAt), backup.appVersion))
                Text(stringResource(R.string.msg_restore_summary))
            }
        }
    }
    errorShown?.let { ErrorDetailsDialog(it) { errorShown = null } }

    return remember(picker) { RestoreAction { picker.launch(BACKUP_MIME_TYPES) } }
}

/**
 * Settings › Backup (LOGIKA §14, SPEC §5.17.6, Dialer's page): what a backup holds, Create backup and Restore from backup, and the note that the messages are not in it (they come with a later version: 4b-2).
 */
@Composable
fun BackupScreen(onBack: () -> Unit, snackbars: SnackbarHostState, messageScope: CoroutineScope) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val lastBackup by app.backup.lastBackup.collectAsStateWithLifecycle()
    var saving by remember { mutableStateOf(false) }
    var errorShown by rememberSaveable(stateSaver = ErrorDetails.saver) { mutableStateOf(null) }
    val savedText = stringResource(R.string.msg_backup_saved)
    val savedWithoutBlocked = stringResource(R.string.msg_backup_saved_without_blocked)
    val writeError = stringResource(R.string.error_backup_write)
    val show = stringResource(R.string.button_show)
    val restore = rememberRestoreAction(snackbars, messageScope)

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        messageScope.launch {
            // The row shows Saving… only when it takes a moment
            val indicator = launch { delay(300); saving = true }
            val result = app.backup.create(uri)
            indicator.cancel()
            saving = false
            when (result) {
                is BackupManager.Created.Saved -> {
                    snackbars.currentSnackbarData?.dismiss()
                    val text = if (result.withoutBlocked) savedWithoutBlocked else savedText
                    snackbars.showSnackbar(AnnotatedString.fromHtml(text.format(result.fileName.htmlEncode())).text, duration = SnackbarDuration.Short)
                }
                is BackupManager.Created.Failed -> messageScope.reportFailure(
                    snackbars, AnnotatedString.fromHtml(writeError.format(result.fileName.htmlEncode())).text, result.details, show,
                ) { errorShown = it }
            }
        }
    }

    SettingsPage(title = stringResource(R.string.title_backup), onBack = onBack) {
        SettingsDescription(stringResource(R.string.desc_backup_contents))
        SettingsGroup {
            row { shapes ->
                CreateBackupRow(shapes, saving, lastBackup?.let { stringResource(R.string.label_last_backup, backupDate(context, it)) } ?: stringResource(R.string.label_no_backup)) {
                    create.launch(backupFileName())
                }
            }
            row { shapes ->
                SegmentedListItem(
                    onClick = restore.pick,
                    shapes = shapes,
                    colors = settingsRowColors(),
                    leadingContent = { RowIcon(R.drawable.ic_settings_backup_restore) },
                    supportingContent = { Text(stringResource(R.string.desc_restore_backup)) },
                ) {
                    Text(stringResource(R.string.label_restore_backup))
                }
            }
        }
        SettingsNote(stringResource(R.string.desc_backup_no_messages))
    }
    errorShown?.let { ErrorDetailsDialog(it) { errorShown = null } }
}

@Composable
private fun CreateBackupRow(shapes: ListItemShapes, saving: Boolean, supporting: String, onClick: () -> Unit) {
    val savingText = stringResource(R.string.label_saving_backup)
    SegmentedListItem(
        onClick = onClick,
        enabled = !saving,
        shapes = shapes,
        colors = settingsRowColors(),
        leadingContent = {
            if (saving) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(40.dp)) }
            else RowIcon(R.drawable.ic_save)
        },
        supportingContent = { Text(if (saving) savingText else supporting) },
        modifier = Modifier.semantics { if (saving) stateDescription = savingText },
    ) {
        Text(stringResource(R.string.label_create_backup))
    }
}
