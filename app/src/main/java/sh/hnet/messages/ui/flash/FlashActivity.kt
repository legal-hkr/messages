package sh.hnet.messages.ui.flash

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.sms.Flash
import sh.hnet.messages.sms.FlashMessages
import sh.hnet.messages.ui.components.DialogConfirmButton
import sh.hnet.messages.ui.components.DialogDismissButton
import sh.hnet.messages.ui.components.formatAddress
import sh.hnet.messages.ui.theme.MessagesTheme

/**
 * Flash (class 0) messages (SPEC §5.3.9, board 09): a translucent window over anything but the lock screen (owner, 30 Nov 2026: the text is private; on a locked phone the window waits behind the lock screen and shows after unlocking, as AOSP Messaging's ClassZeroActivity – the SPEC's "also over the lock screen" dropped), showing the family's information dialog – "Message from: (sender)", the text, the note that it goes when closed without saving; Close, and Save, which writes it into the sender's conversation. One at a time, oldest first, until none waits; each one's notification goes when it is answered.
 */
class FlashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MessagesTheme {
                FlashDialogs(onDone = ::finish)
            }
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, FlashActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

/** The waiting flash messages, shown one after another; [onDone] when none is left. */
@Composable
private fun FlashDialogs(onDone: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val scope = rememberCoroutineScope()
    // Read again after each one goes
    var round by remember { mutableIntStateOf(0) }
    var current by remember { mutableStateOf<Pair<String, Flash>?>(null) }
    var sender by remember { mutableStateOf("") }
    LaunchedEffect(round) {
        val next = withContext(Dispatchers.IO) { FlashMessages.next(app) }
        if (next == null) {
            onDone()
            return@LaunchedEffect
        }
        sender = withContext(Dispatchers.IO) {
            val address = next.second.address
            if (address.isBlank()) app.getString(R.string.label_unknown_sender) else app.people.of(address)?.name ?: formatAddress(app, address)
        }
        current = next
    }
    val shown = current ?: return
    val (id, flash) = shown
    // One answer per message: a second tap while it is written does nothing
    var busy by remember(id) { mutableStateOf(false) }
    // The provider refused the save: said in the dialog, which stays (review: it came back unchanged, and Close then lost it)
    var saveFailed by remember(id) { mutableStateOf(false) }
    val close: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                withContext(Dispatchers.IO) { FlashMessages.remove(app, id) }
                // Answered: its notification goes (not on showing: the window left unanswered keeps it as the way back)
                MessageNotifications.cancelFlash(app, id)
                current = null
                round++
            }
        }
    }
    val save: () -> Unit = {
        if (!busy) {
            busy = true
            scope.launch {
                withContext(Dispatchers.IO) {
                    // Into the sender's conversation, read (the user has just read it); kept for another try if the provider refuses
                    val stored = try {
                        app.store.insertReceived(flash.address, flash.body, flash.date, flash.sent, flash.subId, flash.protocol, flash.replyPath, flash.serviceCenter, read = true)
                    } catch (e: Exception) {
                        Log.e("FlashActivity", "Couldn't save a flash message: ${e.javaClass.simpleName}")
                        null
                    }
                    if (stored != null) {
                        FlashMessages.remove(app, id)
                        MessageNotifications.cancelFlash(app, id)
                    }
                    stored
                }.let { stored ->
                    if (stored == null) {
                        saveFailed = true
                        busy = false
                        return@launch
                    }
                }
                current = null
                round++
            }
        }
    }
    FlashDialog(sender, flash.body, saveFailed, onClose = close, onSave = save)
}

@Composable
private fun FlashDialog(sender: String, text: String, saveFailed: Boolean, onClose: () -> Unit, onSave: () -> Unit) {
    AlertDialog(
        // Back closes it; a tap beside it doesn't (the message would be gone by accident)
        onDismissRequest = onClose,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.title_flash_from, sender)) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(text, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.msg_flash_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (saveFailed) Text(stringResource(R.string.error_flash_not_saved), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { DialogDismissButton(onClick = onClose) { Text(stringResource(R.string.button_close)) } },
        confirmButton = { DialogConfirmButton(onClick = onSave) { Text(stringResource(R.string.button_save)) } },
    )
}
