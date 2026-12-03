package sh.hnet.messages.ui.list

import kotlinx.coroutines.withContext
import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.Scheduled
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.EmptyState
import sh.hnet.messages.ui.components.LocalMessageScope
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.conversation.scheduledTime

/** A scheduled message as the page lists it: its people and title. */
class ScheduledRow(val entry: Scheduled, val people: Map<String, Person>, val title: String)

/** Every scheduled message, soonest first, with its conversation's name (SPEC §5.13). */
class ScheduledViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MessagesApplication

    val rows: StateFlow<List<ScheduledRow>?> = app.database.scheduled().observeAll()
        .combine(app.preferences.display.map { it.lastFirst }) { list, lastFirst ->
            list.map { entry ->
                val people = entry.recipients.mapNotNull { a -> app.people.of(a)?.let { a to it } }.toMap()
                ScheduledRow(entry, people, conversationTitle(app, entry.recipients, people, lastFirst))
            }
        }
        .catch { emit(emptyList()) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun sendNow(id: Long) {
        app.appScope.launch(Dispatchers.IO) { runCatching { app.scheduled.send(id) } }
    }
}

/**
 * Scheduled (SPEC §5.13, from the app menu while something waits): the messages by time, soonest first – avatar, name, the text, the time –; a tap opens Edit (the conversation with it back in the composer and its time), Send now, Cancel in error with Undo. Empty: one sentence.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ScheduledScreen(onBack: () -> Unit, onEdit: (List<String>, Long) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val model: ScheduledViewModel = viewModel { ScheduledViewModel(app) }
    val rows by model.rows.collectAsStateWithLifecycle()
    val snackbars = LocalSnackbars.current
    val messageScope = LocalMessageScope.current
    val cancelled = stringResource(R.string.msg_scheduled_cancelled)
    val undoLabel = stringResource(R.string.button_undo)
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
            title = { Text(stringResource(R.string.title_scheduled), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
        )
        val list = rows ?: return@Column
        if (list.isEmpty()) {
            EmptyState(R.drawable.ic_schedule_send, stringResource(R.string.msg_scheduled_empty))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.entry.id }) { row ->
                ScheduledListRow(
                    row,
                    onEdit = { onEdit(row.entry.recipients, row.entry.id) },
                    onSendNow = { model.sendNow(row.entry.id) },
                    onCancel = {
                        messageScope.launch {
                            val entry = withContext(Dispatchers.IO) { app.scheduled.remove(row.entry.id) } ?: return@launch
                            snackbars.currentSnackbarData?.dismiss()
                            // Off the main thread (review)
                            if (snackbars.showSnackbar(cancelled, actionLabel = undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) app.appScope.launch(Dispatchers.IO) { runCatching { app.scheduled.restore(entry) } }
                        }
                    },
                )
            }
            item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ScheduledListRow(row: ScheduledRow, onEdit: () -> Unit, onSendNow: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().clickable { open = true }.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            ConversationAvatar(row.entry.recipients, row.people, 48.dp)
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(row.entry.text.ifBlank { row.entry.subject ?: stringResource(R.string.label_attachment) }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(scheduledTime(context, row.entry.at), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
        val items = listOf(
            Triple(R.drawable.ic_edit_calendar, R.string.menu_edit, onEdit),
            Triple(R.drawable.ic_send, R.string.menu_send_now, onSendNow),
            Triple(R.drawable.ic_delete, R.string.menu_cancel_scheduled, onCancel),
        )
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                items.forEachIndexed { index, (icon, label, action) ->
                    val error = index == items.lastIndex
                    DropdownMenuItem(
                        text = { Text(stringResource(label), color = if (error) colors.error else Color.Unspecified) },
                        leadingIcon = { Icon(painterResource(icon), contentDescription = null, tint = if (error) colors.error else LocalContentColor.current, modifier = Modifier.size(20.dp)) },
                        shape = MenuDefaults.itemShape(index, items.size).shape,
                        onClick = {
                            open = false
                            action()
                        },
                    )
                }
            }
        }
    }
}
