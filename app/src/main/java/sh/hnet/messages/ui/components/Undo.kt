package sh.hnet.messages.ui.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R

/**
 * Messages deleted with Undo (SPEC §2.6, as Contacts' delete): gone from the views at once, from the provider when the snackbar goes. One for the app's shell and one for a bubble's, each with its own [snackbars] and [scope].
 */
@Composable
fun rememberDeleteWithUndo(snackbars: SnackbarHostState, scope: CoroutineScope): (Set<String>, String) -> Unit {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val undo = stringResource(R.string.button_undo)
    return remember(snackbars, scope, undo) {
        { keys, message ->
            app.deletes.delete(keys)
            scope.launch {
                snackbars.currentSnackbarData?.dismiss()
                // Carried out elsewhere meanwhile (the app left the screen, another delete): Undo has nothing left to offer
                val watch = launch {
                    app.deletes.waiting.first { it != keys }
                    snackbars.currentSnackbarData?.dismiss()
                }
                val result = try {
                    snackbars.showSnackbar(message, actionLabel = undo, duration = SnackbarDuration.Short)
                } catch (e: CancellationException) {
                    // The screen went (recreated, closed) with the snackbar: no Undo any more, so the delete is carried out
                    if (app.deletes.waiting.value == keys) app.deletes.commit()
                    throw e
                } finally {
                    watch.cancel()
                }
                if (app.deletes.waiting.value == keys) {
                    if (result == SnackbarResult.ActionPerformed) app.deletes.undo() else app.deletes.commit()
                }
            }
        }
    }
}
