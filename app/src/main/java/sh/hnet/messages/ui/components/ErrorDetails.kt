package sh.hnet.messages.ui.components

import android.content.ClipData
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import sh.hnet.messages.R

/** An error's sentence and its details, for the Show dialog. */
class ErrorDetails(val message: String, val details: String) {
    companion object {
        /** Keeps a shown dialog through a recreated screen (dark theme, font size, the app's language). */
        val saver: Saver<ErrorDetails?, List<String>> = Saver(save = { error -> error?.let { listOf(it.message, it.details) } }, restore = { ErrorDetails(it[0], it[1]) })
    }
}

/** Shows an error snackbar with Show, which opens its details. */
fun CoroutineScope.reportFailure(snackbars: SnackbarHostState, message: String, details: String, show: String, onShow: (ErrorDetails) -> Unit) = launch {
    snackbars.currentSnackbarData?.dismiss()
    if (snackbars.showSnackbar(message, actionLabel = show, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
        onShow(ErrorDetails(message, details))
    }
}

/**
 * The error-details dialog: the sentence, the details (selectable), Copy and Close. Details are
 * shown, never logged. [extra] adds a button before Close (as Contacts' import has one).
 */
@Composable
fun ErrorDetailsDialog(error: ErrorDetails, extra: Pair<String, () -> Unit>? = null, onDismiss: () -> Unit) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val copied = stringResource(R.string.msg_copied)
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(error.message) },
        text = {
            SelectionContainer(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                Text(error.details, style = MaterialTheme.typography.bodySmall)
            }
        },
        // One flowing row for the two or three buttons (the code review of 27 Nov 2026): the dialog's own row moves a whole slot to the next line, never part of one, so a Row of Undo import and Close in one slot was squeezed in Polish at 360 dp and a large font
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogDismissButton(onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, error.message + "\n" + error.details)))
                        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.button_copy)) }
                extra?.let { (label, action) ->
                    DialogDismissButton(onClick = {
                        action()
                        onDismiss()
                    }) { Text(label) }
                }
                DialogConfirmButton(onClick = onDismiss) { Text(stringResource(R.string.button_close)) }
            }
        },
    )
}
