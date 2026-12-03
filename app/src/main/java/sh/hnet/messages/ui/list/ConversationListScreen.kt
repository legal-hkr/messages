@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.list

import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.ui.conversation.scheduledTime
import androidx.compose.ui.platform.LocalConfiguration
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.RulePrefixes
import sh.hnet.messages.model.RuleReason
import sh.hnet.messages.phone.Access
import sh.hnet.messages.ui.blocking.BlockTargets
import sh.hnet.messages.ui.blocking.rememberBlockTargets
import sh.hnet.messages.ui.conversation.Intents
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.ui.components.LocalMessageScope
import androidx.compose.ui.platform.LocalResources
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.messages.DisplaySettings
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.data.DeleteQueue
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.MuteFor
import sh.hnet.messages.model.Organizing
import sh.hnet.messages.model.Snippet
import sh.hnet.messages.model.SwipeAction
import sh.hnet.messages.model.Who
import sh.hnet.messages.phone.PhoneProblem
import sh.hnet.messages.phone.PhoneProblems
import sh.hnet.messages.phone.PhoneStateWatcher
import sh.hnet.messages.ui.components.ConfirmDestructiveDialog
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.EmptyState
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbarLift
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.ProblemCard
import sh.hnet.messages.ui.components.SimChip
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.components.formatCount
import sh.hnet.messages.ui.components.listTime
import sh.hnet.messages.ui.conversation.SelectionBar
import sh.hnet.messages.ui.search.SearchField
import sh.hnet.messages.ui.search.SearchResults
import sh.hnet.messages.ui.search.SearchViewModel
import sh.hnet.messages.ui.welcome.AccessCards
import sh.hnet.messages.ui.welcome.rememberAccess

/**
 * The conversation list, the app's home (SPEC §5.2, boards 01–02): the access cards, then the pinned conversations as a group at the top, then every other one newest first – archived ones aside, on the Archive page. A long press selects (SPEC §5.2.4, as Contacts' list): the selection's bar and floating toolbar – Pin, Archive, Mark read or unread, Mute, Delete. Until search (3a-3) the top bar is the app's name with the app menu.
 */
@Composable
fun ConversationListScreen(onOpenConversation: (Long) -> Unit, onNewConversation: () -> Unit, onOpenSettings: () -> Unit, onOpenArchive: () -> Unit, onOpenBlocked: () -> Unit, onOpenScheduled: () -> Unit = {}, onDelete: (Set<String>, String) -> Unit, onUndoable: (String, () -> Unit) -> Unit, onOpenAt: (Long, String) -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    // Made by hand: the default factory finds no one-argument constructor (review: the list crashed on start)
    val model: ConversationListViewModel = viewModel { ConversationListViewModel(app) }
    ListPage(model, ListFolder.HOME, onBack = {}, onOpenConversation = onOpenConversation, onNewConversation = onNewConversation, onOpenSettings = onOpenSettings, onOpenArchive = onOpenArchive, onOpenBlocked = onOpenBlocked, onOpenScheduled = onOpenScheduled, onDelete = onDelete, onUndoable = onUndoable, onOpenAt = onOpenAt)
}

/** The Archive page (SPEC §5.10): the archived conversations, with the same rows, selection (Unarchive in Archive's place) and deletes. */
@Composable
fun ArchiveScreen(onBack: () -> Unit, onOpenConversation: (Long) -> Unit, onDelete: (Set<String>, String) -> Unit, onUndoable: (String, () -> Unit) -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val model: ConversationListViewModel = viewModel(key = "archive") { ConversationListViewModel(app, ListFolder.ARCHIVE) }
    ListPage(model, ListFolder.ARCHIVE, onBack = onBack, onOpenConversation = onOpenConversation, onNewConversation = {}, onOpenSettings = {}, onOpenArchive = {}, onOpenBlocked = {}, onDelete = onDelete, onUndoable = onUndoable, onOpenAt = { _, _ -> })
}

/**
 * The Blocked folder (SPEC §5.11): the conversations the rules caught, each with the rule under its name; opened, it comes back here. The selection's Not spam moves them to the list, Delete deletes them; Empty folder in the menu (asked first). Above the rows what the folder is, and that old messages go when that is on.
 */
@Composable
fun BlockedScreen(onBack: () -> Unit, onOpenConversation: (Long) -> Unit, onDelete: (Set<String>, String) -> Unit, onUndoable: (String, () -> Unit) -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val model: ConversationListViewModel = viewModel(key = "blocked") { ConversationListViewModel(app, ListFolder.BLOCKED) }
    ListPage(model, ListFolder.BLOCKED, onBack = onBack, onOpenConversation = onOpenConversation, onNewConversation = {}, onOpenSettings = {}, onOpenArchive = {}, onOpenBlocked = {}, onDelete = onDelete, onUndoable = onUndoable, onOpenAt = { _, _ -> })
}

@Composable
private fun ListPage(
    model: ConversationListViewModel,
    folder: ListFolder,
    onBack: () -> Unit,
    onOpenConversation: (Long) -> Unit,
    onNewConversation: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenArchive: () -> Unit,
    onOpenBlocked: () -> Unit,
    onDelete: (Set<String>, String) -> Unit,
    onUndoable: (String, () -> Unit) -> Unit,
    onOpenAt: (Long, String) -> Unit,
    onOpenScheduled: () -> Unit = {},
) {
    val archive = folder == ListFolder.ARCHIVE
    val blocked = folder == ListFolder.BLOCKED
    val state by model.state.collectAsStateWithLifecycle()
    // Search (SPEC §5.9, the family's: the magnifier in the top bar turns it into the field, the results in the list's place)
    val app = LocalContext.current.applicationContext as MessagesApplication
    val search: SearchViewModel = viewModel(key = "search") { SearchViewModel(app, null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val closeSearch = {
        searching = false
        search.clear()
    }
    BackHandler(enabled = searching) { closeSearch() }
    val access = rememberAccess()
    LifecycleResumeEffect(Unit) {
        model.refreshAccess()
        onPauseOrDispose { }
    }
    // The role given or taken while on screen (the card's dialog): read again
    LaunchedEffect(access.state.role) { model.refreshAccess() }
    val snackbars = LocalSnackbars.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    // Block's Undo in the shell: the snackbar outlives the page
    val messageScope = LocalMessageScope.current
    val noContactsApp = stringResource(R.string.msg_no_app_for_link)
    val rows = (state as? ListState.Ready)?.rows.orEmpty()
    // Null until read: no swipe acts on the defaults before the setting is known (review)
    val display by model.display.collectAsStateWithLifecycle(null)

    // The selection (SPEC §5.2.4) by thread; conversations gone meanwhile leave it, and an empty one ends it
    var selectedIds by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    val selected = rows.filter { it.conversation.threadId in selectedIds }
    // Only against the list as read: while it loads, a selection kept through a recreation would be dropped (review)
    LaunchedEffect(rows) { if (state is ListState.Ready && selectedIds.isNotEmpty()) selectedIds = selectedIds.filter { id -> rows.any { it.conversation.threadId == id } } }
    val selecting = selectedIds.isNotEmpty()
    BackHandler(enabled = selecting) { selectedIds = emptyList() }
    val toggle: (ConversationRow) -> Unit = { row ->
        val id = row.conversation.threadId
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    var askDelete by remember { mutableStateOf<List<ConversationRow>?>(null) }
    var askEmpty by rememberSaveable { mutableStateOf(false) }
    val movedSaid = stringResource(R.string.msg_moved_to_conversations)
    val pinLimit = stringResource(R.string.msg_pin_limit, Organizing.MAX_PINNED)
    val nothingToMark = stringResource(R.string.msg_nothing_to_mark_unread)
    val archivedSaid = stringResource(R.string.msg_archived)
    val unarchivedSaid = stringResource(R.string.msg_unarchived)
    val deletedOne = stringResource(R.string.msg_conversation_deleted)
    val deletedMany = stringResource(R.string.msg_conversations_deleted)
    val delete: (List<ConversationRow>) -> Unit = { chosen ->
        onDelete(chosen.mapTo(HashSet()) { DeleteQueue.thread(it.conversation.threadId) }, if (chosen.size == 1) deletedOne else deletedMany.format(chosen.size))
    }
    // A swipe's action (SPEC §5.2.3): archive (in Archive, back to the list) and delete at once with Undo, no dialog – spam must go in one gesture; read or unread
    val swiped: (ConversationRow, SwipeAction) -> Unit = { row, action ->
        when (action) {
            SwipeAction.ARCHIVE -> onUndoable((if (archive) unarchivedSaid else archivedSaid).format(1), model.archive(listOf(row), !archive))
            SwipeAction.DELETE -> delete(listOf(row))
            SwipeAction.READ -> model.markRead(listOf(row), row.conversation.unread > 0) { scope.launch { snackbars.showSnackbar(nothingToMark, duration = SnackbarDuration.Short) } }
            SwipeAction.OFF -> Unit
        }
    }

    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection)) {
        when {
            searching -> SearchField(search.field, onClose = closeSearch, onClear = search::clear)
            selecting -> SelectionBar(selected.size, selected.size == rows.size, onClose = { selectedIds = emptyList() }, onSelectAll = {
                selectedIds = if (selected.size == rows.size) emptyList() else rows.map { it.conversation.threadId }
            })
            archive || blocked -> TopAppBar(
                navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
                title = { Text(stringResource(if (blocked) R.string.title_blocked_folder else R.string.title_archive), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                actions = {
                    // Empty folder (SPEC §5.11), in error, asked first
                    if (blocked && rows.isNotEmpty()) EmptyFolderMenu(onEmpty = { askEmpty = true })
                },
                scrollBehavior = scroll,
            )
            else -> TopAppBar(
                title = { Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                actions = {
                    // Only with the messages to search (review: without the role it said "No results")
                    if (state is ListState.Ready) {
                        TooltipIconButton(R.drawable.ic_search, stringResource(R.string.content_description_search), {
                            selectedIds = emptyList()
                            searching = true
                        })
                    }
                    AppMenu(model, unread = rows.any { it.conversation.unread > 0 }, onOpenArchive = onOpenArchive, onOpenBlocked = onOpenBlocked, onOpenScheduled = onOpenScheduled, onOpenSettings = onOpenSettings, onUndoable = onUndoable)
                },
                scrollBehavior = scroll,
            )
        }
        if (searching) {
            // Watched only while searching (review: the search read every conversation behind the list)
            val searchState by search.state.collectAsStateWithLifecycle()
            SearchResults(
                searchState,
                onSearchAll = search::searchAll,
                onOpenConversation = onOpenConversation,
                onOpenMessage = { found -> onOpenAt(found.threadId, found.key) },
                onMore = search::more,
            )
        } else when (val current = state) {
            ListState.Loading -> Loading()
            ListState.NoRole -> Column(Modifier.fillMaxSize()) {
                AccessCards(access, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                EmptyState(R.drawable.ic_sms, stringResource(R.string.msg_list_needs_role))
            }
            is ListState.Ready -> {
                val pinned = current.rows.filter { it.pinned }
                val others = current.rows.filter { !it.pinned }
                LazyColumn(Modifier.fillMaxSize()) {
                    // What the folder is (SPEC §5.11), and that old messages go when that is on
                    if (blocked) item(key = "note", contentType = "note") { BlockedNote(model) }
                    if (folder == ListFolder.HOME) {
                        item(key = "cards", contentType = "cards") { AccessCards(access, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                        // What keeps the phone from sending, one card at a time (SPEC §5.18)
                        item(key = "phone", contentType = "cards") { PhoneCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                    }
                    if (current.rows.isEmpty()) {
                        item(key = "empty", contentType = "empty") {
                            if (archive) {
                                EmptyState(R.drawable.ic_archive, stringResource(R.string.msg_archive_empty), Modifier.heightIn(min = 480.dp))
                            } else if (blocked) {
                                EmptyState(R.drawable.ic_block, stringResource(R.string.msg_blocked_folder_empty), Modifier.heightIn(min = 480.dp))
                            } else {
                                EmptyState(R.drawable.ic_chat, stringResource(R.string.msg_empty_conversations), Modifier.heightIn(min = 480.dp))
                            }
                        }
                    }
                    // With something pinned, the two parts are named (owner, 1 Dec 2026: Music's section headers – primary, titleLarge, 16 dp above and 8 below); without, no headers
                    if (pinned.isNotEmpty()) item(key = "header-pinned", contentType = "header") { SectionHeader(stringResource(R.string.title_pinned)) }
                    // No item animation on the rows (Dialer's fix of its Recents, as the owner found it here too, 3 Dec 2026): with the list's stretch at its ends the animated rows lagged behind the headers, sliding off the bottom and back
                    // The pinned ones as plain rows under their header, a pin before the name (owner, 1 Dec 2026: with the headers the segmented group of SPEC §5.2.2 told nothing more)
                    items(pinned, key = { it.conversation.threadId }, contentType = { "row" }) { row ->
                        SwipeableRow(row, display ?: DisplaySettings(), archive, enabled = !selecting && display != null && !blocked, onSwipe = swiped) {
                            ConversationRowItem(
                                row,
                                selected = row.conversation.threadId in selectedIds,
                                onClick = { if (selecting) toggle(row) else onOpenConversation(row.conversation.threadId) },
                                onLongClick = { toggle(row) },
                            )
                        }
                    }
                    if (pinned.isNotEmpty() && others.isNotEmpty()) item(key = "header-recent", contentType = "header") { SectionHeader(stringResource(R.string.title_recent)) }
                    items(others, key = { it.conversation.threadId }, contentType = { "row" }) { row ->
                        SwipeableRow(row, display ?: DisplaySettings(), archive, enabled = !selecting && display != null && !blocked, onSwipe = swiped) {
                            ConversationRowItem(
                                row,
                                selected = row.conversation.threadId in selectedIds,
                                onClick = { if (selecting) toggle(row) else onOpenConversation(row.conversation.threadId) },
                                onLongClick = { toggle(row) },
                            )
                        }
                    }
                    // Room for the FAB or the selection's toolbar under the last row
                    item(key = "bottom", contentType = "inset") { Spacer(Modifier.padding(bottom = 88.dp).windowInsetsBottomHeight(WindowInsets.navigationBars)) }
                }
            }
        }
    }
        val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
        if (selecting) {
            // The selection's actions (SPEC §5.2.4), as Contacts': centred, 40 dp above the navigation bar
            ListSelectionToolbar(
                selected,
                archive = archive,
                blocked = blocked,
                onNotSpam = {
                    val chosen = selected
                    val undo = model.notSpam(chosen)
                    selectedIds = emptyList()
                    onUndoable(movedSaid, undo)
                },
                onPin = { on ->
                    // A sixth asks to unpin one (SPEC §5.2.2)
                    if (!model.pin(selected, on)) scope.launch { snackbars.showSnackbar(pinLimit, duration = SnackbarDuration.Short) }
                    selectedIds = emptyList()
                },
                onArchive = { on ->
                    val chosen = selected
                    val undoArchive = model.archive(chosen, on)
                    selectedIds = emptyList()
                    // The rows leave the list: said, with Undo (SPEC §5.2.3) – in the app's shell, so leaving this page doesn't take the Undo away (review)
                    onUndoable((if (on) archivedSaid else unarchivedSaid).format(chosen.size), undoArchive)
                },
                onRead = { read ->
                    model.markRead(selected, read) { scope.launch { snackbars.showSnackbar(nothingToMark, duration = SnackbarDuration.Short) } }
                    selectedIds = emptyList()
                },
                onMute = { time ->
                    model.mute(selected, time)
                    selectedIds = emptyList()
                },
                onBlock = { targets ->
                    targets.toggle(app.blocked, resources, snackbars, messageScope)
                    selectedIds = emptyList()
                },
                onAddContact = { address ->
                    selectedIds = emptyList()
                    if (!Intents.addContact(context, address)) scope.launch { snackbars.showSnackbar(noContactsApp, duration = SnackbarDuration.Short) }
                },
                onDelete = {
                    // One at once with Undo; several asked first (SPEC §5.2.4)
                    if (selected.size == 1) delete(selected) else askDelete = selected
                    if (selected.size == 1) selectedIds = emptyList()
                },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 40.dp + lift.coerceAtLeast(0.dp)),
            )
        } else if (folder == ListFolder.HOME && !searching) {
            // New conversation (SPEC §5.2; the family's decision 9): a pill centred at the bottom with its words; none without the role (nothing could be sent)
            AnimatedVisibility(
                visible = state is ListState.Ready,
                enter = scaleIn(),
                exit = scaleOut(),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + lift.coerceAtLeast(0.dp)),
            ) {
                ExtendedFloatingActionButton(
                    onClick = onNewConversation,
                    icon = { Icon(painterResource(R.drawable.ic_chat), contentDescription = null) },
                    text = { Text(stringResource(R.string.title_new_conversation)) },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                )
            }
        }
    }
    // Empty folder (SPEC §5.11): every caught conversation, as a delete of several (Undo in the shell)
    if (askEmpty) {
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_delete,
            title = stringResource(R.string.title_empty_blocked_folder),
            text = AnnotatedString(stringResource(R.string.msg_delete_messages)),
            confirmLabel = stringResource(R.string.button_empty_folder),
            onConfirm = {
                askEmpty = false
                selectedIds = emptyList()
                if (rows.isNotEmpty()) delete(rows)
            },
            onDismiss = { askEmpty = false },
        )
    }
    askDelete?.let { chosen ->
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_delete,
            title = stringResource(R.string.title_delete_conversations, chosen.size),
            text = AnnotatedString(stringResource(R.string.msg_delete_messages)),
            confirmLabel = stringResource(R.string.button_delete),
            onConfirm = {
                askDelete = null
                selectedIds = emptyList()
                delete(chosen)
            },
            onDismiss = { askDelete = null },
        )
    }
}

/** Nothing for 300 ms, then the indicator (SPEC §5.2.6): a quick read shows no flash. */
@Composable
private fun Loading() {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        show = true
    }
    if (show) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
}

/** The app menu (SPEC §3.1): Archive and Blocked; Mark all as read while something is unread (SPEC §5.2.5, with Undo); Settings. Scheduled and Blocked join with their stages. */
@Composable
private fun AppMenu(model: ConversationListViewModel, unread: Boolean, onOpenArchive: () -> Unit, onOpenBlocked: () -> Unit, onOpenScheduled: () -> Unit, onOpenSettings: () -> Unit, onUndoable: (String, () -> Unit) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val showBlocked by model.showBlocked.collectAsStateWithLifecycle()
    val anyScheduled by model.anyScheduled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val markedRead = stringResource(R.string.msg_marked_read)
    val groups = buildList {
        // Blocked beside Archive, once a rule is on or something was caught (SPEC §5.11)
        // Archive, Scheduled while something waits, Blocked (SPEC §3.1)
        add(listOfNotNull(Triple(R.drawable.ic_archive, R.string.title_archive, onOpenArchive), if (anyScheduled) Triple(R.drawable.ic_schedule_send, R.string.title_scheduled, onOpenScheduled) else null, if (showBlocked) Triple(R.drawable.ic_block, R.string.title_blocked_folder, onOpenBlocked) else null))
        if (unread) {
            add(listOf(Triple(R.drawable.ic_mark_chat_read, R.string.menu_mark_all_read) {
                scope.launch {
                    val keys = model.markAllRead()
                    // In the shell: the menu leaves the screen with a selection or a page (review)
                    if (keys.isNotEmpty()) onUndoable(markedRead) { model.undoMarkAllRead(keys) }
                }
            }))
        }
        add(listOf(Triple(R.drawable.ic_settings, R.string.title_settings, onOpenSettings)))
    }
    Box {
        TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.content_description_more), { open = true })
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            groups.forEachIndexed { groupIndex, items ->
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(groupIndex, groups.size)) {
                    items.forEachIndexed { index, (icon, label, action) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp)) },
                            shape = MenuDefaults.itemShape(index, items.size).shape,
                            onClick = {
                                open = false
                                action()
                            },
                        )
                    }
                }
                if (groupIndex < groups.lastIndex) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            }
        }
    }
}

/**
 * A row (SPEC §5.2.1): the avatar, the name (with the pin and the muted mark) and the snippet, the time and the unread count; unread rows in stronger type. A long press selects; selected, the row is on `secondaryContainer` with 20 dp corners, 8 dp in from the sides, and a check takes the avatar's place (SPEC §5.2.4, as Contacts'). A pinned row has a pin before its name.
 */
@Composable
private fun ConversationRowItem(row: ConversationRow, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lastFirst = LocalLastFirst.current
    val conversation = row.conversation
    val unread = conversation.unread > 0
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val container by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.surface,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "rowContainer",
    )
    val clip = if (selected) RoundedCornerShape(20.dp) else RectangleShape
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = if (selected) 8.dp else 0.dp)
            .clip(clip)
            .background(container)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .heightIn(min = 72.dp)
            .padding(horizontal = if (selected) 8.dp else 16.dp, vertical = 8.dp),
    ) {
        Crossfade(selected, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "rowAvatar") { isSelected ->
            if (isSelected) SelectedMark(48.dp) else ConversationAvatar(conversation.addresses, row.people, 48.dp)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // Pinned (owner, 1 Dec 2026): push_pin before the name, as quiet as the muted mark after it
                if (row.pinned) Icon(painterResource(R.drawable.ic_push_pin), contentDescription = stringResource(R.string.content_description_pinned), tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(
                    conversationTitle(context, conversation.addresses, row.people, lastFirst),
                    style = type.bodyLarge,
                    fontWeight = if (unread) FontWeight.SemiBold else null,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // Muted (SPEC §5.2.1): notifications_off after the name
                if (row.muted) Icon(painterResource(R.drawable.ic_notifications_off), contentDescription = stringResource(R.string.content_description_muted), tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
            SnippetLine(row, unread)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                listTime(conversation.latest.date),
                style = type.labelSmall,
                color = if (unread) colors.primary else colors.onSurfaceVariant,
                fontWeight = if (unread) FontWeight.SemiBold else null,
                maxLines = 1,
            )
            if (unread) UnreadBadge(conversation.unread)
            row.sim?.let { SimChip(it) }
        }
    }
}

/**
 * A row that swipes (SPEC §5.2.3, Settings › Display; Music's swipe-to-remove): right and left as set, off while selecting. Behind it, only while swiping, the action's color, icon and word at the side it comes from – Archive (in Archive: Unarchive) on `secondaryContainer`, Delete on `errorContainer`, read or unread on `tertiaryContainer` –. The row snaps back after its action (an archived or deleted one leaves the list anyway; one put back by Undo comes back whole, as its state is kept per key).
 */
@Composable
private fun SwipeableRow(row: ConversationRow, display: DisplaySettings, archive: Boolean, enabled: Boolean, onSwipe: (ConversationRow, SwipeAction) -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val dismiss = rememberSwipeToDismissBoxState()
    val swipedNow by rememberUpdatedState(onSwipe)
    val rowNow by rememberUpdatedState(row)
    // Archived or deleted, until the list drops the row a moment later: out of sight rather than springing back (Dialer's SwipeToRemove; review)
    var removed by remember { mutableStateOf(false) }
    LaunchedEffect(dismiss.currentValue) {
        val action = when (dismiss.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> display.swipeRight
            SwipeToDismissBoxValue.EndToStart -> display.swipeLeft
            SwipeToDismissBoxValue.Settled -> null
        }
        if (action != null) {
            val leaves = action == SwipeAction.ARCHIVE || action == SwipeAction.DELETE
            if (leaves) removed = true
            swipedNow(rowNow, action)
            // Saved per key: a row put back by Undo would act again. One that stays (read or unread) slides back
            if (leaves) dismiss.snapTo(SwipeToDismissBoxValue.Settled) else dismiss.reset()
        }
    }
    // Still here a while later (the change refused, the row back): shown again
    LaunchedEffect(removed) {
        if (removed) {
            delay(SHOW_AGAIN_MS)
            removed = false
        }
    }
    SwipeToDismissBox(
        state = dismiss,
        enableDismissFromStartToEnd = enabled && display.swipeRight != SwipeAction.OFF,
        enableDismissFromEndToStart = enabled && display.swipeLeft != SwipeAction.OFF,
        gesturesEnabled = enabled,
        modifier = modifier,
        backgroundContent = {
            val fromStart = dismiss.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val action = when (dismiss.dismissDirection) {
                SwipeToDismissBoxValue.StartToEnd -> display.swipeRight
                SwipeToDismissBoxValue.EndToStart -> display.swipeLeft
                SwipeToDismissBoxValue.Settled -> null
            }
            if (action != null && action != SwipeAction.OFF && !removed) SwipeBackground(action, fromStart, archive, unread = row.conversation.unread > 0)
        },
    ) { Box(Modifier.alpha(if (removed) 0f else 1f)) { content() } }
}

/** How long a swiped-away row stays out of sight while still in the list. */
private const val SHOW_AGAIN_MS = 2_000L

@Composable
private fun SwipeBackground(action: SwipeAction, fromStart: Boolean, archive: Boolean, unread: Boolean) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (action) {
        SwipeAction.DELETE -> colors.errorContainer to colors.onErrorContainer
        SwipeAction.READ -> colors.tertiaryContainer to colors.onTertiaryContainer
        else -> colors.secondaryContainer to colors.onSecondaryContainer
    }
    val (icon, label) = when (action) {
        SwipeAction.ARCHIVE -> if (archive) R.drawable.ic_unarchive to R.string.tooltip_unarchive else R.drawable.ic_archive to R.string.tooltip_archive
        SwipeAction.DELETE -> R.drawable.ic_delete to R.string.button_delete
        else -> if (unread) R.drawable.ic_mark_chat_read to R.string.tooltip_mark_read else R.drawable.ic_mark_chat_unread to R.string.tooltip_mark_unread
    }
    Row(
        Modifier.fillMaxSize().background(container).padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, if (fromStart) Alignment.Start else Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (fromStart) Icon(painterResource(icon), contentDescription = null, tint = content)
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!fromStart) Icon(painterResource(icon), contentDescription = null, tint = content)
    }
}

/** A part of the list's name (Music's section header): primary, titleLarge, 16 dp above and 8 below. */
@Composable
internal fun SectionHeader(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** A selected row's avatar (SPEC §5.2.4, Contacts'): a primary circle with a check. */
@Composable
private fun SelectedMark(size: Dp) {
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/**
 * The list selection's actions (SPEC §5.2.4) in a floating toolbar, as Contacts': Pin or Unpin (not in Archive), Archive or Unarchive, Mark as read (while any is unread) or unread, Mute (its times in the family's menu) or Unmute (while all are muted), Delete last in the error color. Add to contacts and Block come with the unknown senders and blocking (3b).
 */
@Composable
private fun ListSelectionToolbar(
    selected: List<ConversationRow>,
    archive: Boolean,
    blocked: Boolean,
    onNotSpam: () -> Unit,
    onPin: (Boolean) -> Unit,
    onArchive: (Boolean) -> Unit,
    onRead: (Boolean) -> Unit,
    onMute: (MuteFor?) -> Unit,
    onBlock: (BlockTargets) -> Unit,
    onAddContact: (String) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Block (SPEC §5.11): one-to-one conversations only, each one's number or sender name; Unblock when every one is blocked
    val singles = selected.mapNotNull { it.conversation.addresses.singleOrNull() }
    val blockTargets = rememberBlockTargets(if (singles.size == selected.size) singles else emptyList())
    val context = LocalContext.current
    // Add to contacts (SPEC §5.2.2): one conversation with one number not in the contacts
    val addable = selected.singleOrNull()?.let { row -> row.conversation.addresses.singleOrNull()?.takeIf { Addresses.kind(it) == AddressKind.NUMBER && row.people[it] == null && Access.contactsGranted(context) } }
    val allPinned = selected.isNotEmpty() && selected.all { it.pinned }
    val anyUnread = selected.any { it.conversation.unread > 0 }
    val allMuted = selected.isNotEmpty() && selected.all { it.muted }
    var muting by remember { mutableStateOf(false) }
    HorizontalFloatingToolbar(
        expanded = true,
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainer),
        expandedShadowElevation = 3.dp,
        modifier = modifier,
    ) {
        // In the Blocked folder: Not spam, read or unread, Block, Delete – no pin, archive or mute for what isn't on the list
        if (blocked) TooltipIconButton(R.drawable.ic_move_to_inbox, stringResource(R.string.button_not_spam), onNotSpam)
        if (!archive && !blocked) {
            TooltipIconButton(if (allPinned) R.drawable.ic_keep_off else R.drawable.ic_push_pin, stringResource(if (allPinned) R.string.tooltip_unpin else R.string.tooltip_pin), { onPin(!allPinned) })
        }
        if (!blocked) TooltipIconButton(if (archive) R.drawable.ic_unarchive else R.drawable.ic_archive, stringResource(if (archive) R.string.tooltip_unarchive else R.string.tooltip_archive), { onArchive(!archive) })
        TooltipIconButton(if (anyUnread) R.drawable.ic_mark_chat_read else R.drawable.ic_mark_chat_unread, stringResource(if (anyUnread) R.string.tooltip_mark_read else R.string.tooltip_mark_unread), { onRead(anyUnread) })
        if (!blocked) Box {
            TooltipIconButton(if (allMuted) R.drawable.ic_notifications else R.drawable.ic_notifications_off, stringResource(if (allMuted) R.string.tooltip_unmute else R.string.tooltip_mute), {
                if (allMuted) onMute(null) else muting = true
            })
            MuteMenu(expanded = muting, onDismiss = { muting = false }, onChoose = { time ->
                muting = false
                onMute(time)
            })
        }
        blockTargets?.let { targets ->
            TooltipIconButton(R.drawable.ic_block, stringResource(if (targets.allBlocked) R.string.tooltip_unblock else R.string.tooltip_block), { onBlock(targets) })
        }
        addable?.let { address -> TooltipIconButton(R.drawable.ic_person_add, stringResource(R.string.label_add_contact), { onAddContact(address) }) }
        TooltipIconButton(
            R.drawable.ic_delete,
            stringResource(R.string.button_delete),
            onDelete,
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
        )
    }
}

/** How long to mute (SPEC §5.3.1): 1 hour, 8 hours, 1 day, until turned off – the family's menu. */
@Composable
fun MuteMenu(expanded: Boolean, onDismiss: () -> Unit, onChoose: (MuteFor) -> Unit) {
    val times = listOf(MuteFor.HOUR to R.string.label_mute_hour, MuteFor.EIGHT_HOURS to R.string.label_mute_eight_hours, MuteFor.DAY to R.string.label_mute_day, MuteFor.UNTIL_TURNED_OFF to R.string.label_mute_forever)
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
            times.forEachIndexed { index, (time, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    shape = MenuDefaults.itemShape(index, times.size).shape,
                    onClick = { onChoose(time) },
                )
            }
        }
    }
}

/** The unread count (SPEC §5.2.1): `primary`, 20 dp high, "99+" above 99. */
@Composable
private fun UnreadBadge(count: Int) {
    val text = if (count > 99) "99+" else formatCount(count)
    Box(
        Modifier.sizeIn(minWidth = 20.dp, minHeight = 20.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1)
    }
}

/** The second line (SPEC §5.2.1): a state, or who wrote and the beginning of what, with an attachment's icon. */
@Composable
private fun SnippetLine(row: ConversationRow, unread: Boolean) {
    val colors = MaterialTheme.colorScheme
    val color = if (unread) colors.onSurface else colors.onSurfaceVariant
    val weight = if (unread) FontWeight.Medium else null
    // In the Blocked folder the rule that caught it (SPEC §5.11: "Rule: prefix +44")
    row.rule?.let { rule ->
        SnippetText(stringResource(R.string.label_rule_line, ruleName(rule)), color, weight)
        return
    }
    when (val snippet = row.snippet) {
        Snippet.Sending -> SnippetText(stringResource(R.string.label_sending), color, weight)
        Snippet.Failed -> SnippetText(stringResource(R.string.label_not_sent), colors.error, FontWeight.Medium, R.drawable.ic_error)
        Snippet.Queued -> SnippetText(stringResource(R.string.label_waiting_service), color, weight)
        Snippet.NotDownloaded -> SnippetText(stringResource(R.string.label_mms_message), color, weight, R.drawable.ic_download)
        is Snippet.Scheduled -> SnippetText(stringResource(R.string.label_scheduled_for, scheduledTime(LocalContext.current, snippet.at)), color, weight, R.drawable.ic_schedule_send)
        is Snippet.Draft -> {
            // "Draft:" in primary, medium (SPEC §5.2.1), then the text as the line's other snippets
            val text = buildAnnotatedString {
                withStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)) { append(stringResource(R.string.label_draft)) }
                append(' ')
                append(snippet.text)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        is Snippet.Content -> {
            val body = snippet.text.ifEmpty { snippet.attachment?.let { stringResource(it.label()) }.orEmpty() }
            val text = when (val who = snippet.who) {
                Who.You -> stringResource(R.string.label_you_prefix, body)
                is Who.Member -> stringResource(R.string.label_sender_prefix, row.member ?: who.address, body)
                Who.Nobody -> body
            }
            SnippetText(text, color, weight, snippet.attachment?.icon())
        }
        is Snippet.Reacted -> {
            val body = if (snippet.removed || snippet.emoji == null) stringResource(R.string.label_snippet_reaction_removed, snippet.quote) else stringResource(R.string.label_snippet_reaction, snippet.emoji, snippet.quote)
            val text = when (val who = snippet.who) {
                is Who.Member -> stringResource(R.string.label_sender_prefix, row.member ?: who.address, body)
                else -> body
            }
            SnippetText(text, color, weight)
        }
    }
}

@Composable
private fun SnippetText(text: String, color: Color, weight: FontWeight?, @DrawableRes icon: Int? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** An attachment's name in the snippet and the bubble. */
fun AttachmentKind.label(): Int = when (this) {
    AttachmentKind.PHOTO -> R.string.label_photo
    AttachmentKind.VIDEO -> R.string.label_video
    AttachmentKind.AUDIO -> R.string.label_voice_note
    AttachmentKind.CONTACT -> R.string.label_contact
    AttachmentKind.FILE -> R.string.label_file
}

/** An attachment's icon in the snippet and the bubble. */
@DrawableRes
fun AttachmentKind.icon(): Int = when (this) {
    AttachmentKind.PHOTO -> R.drawable.ic_photo
    AttachmentKind.VIDEO -> R.drawable.ic_videocam
    AttachmentKind.AUDIO -> R.drawable.ic_mic
    AttachmentKind.CONTACT -> R.drawable.ic_contact_page
    AttachmentKind.FILE -> R.drawable.ic_attach_file
}

/**
 * The phone's problem for messages (SPEC §5.18, board 16), Dialer's cards: no SIM or a locked one (nothing can be sent or received), airplane mode (with a way to switch it off, as Dialer) and no service – messages wait for service and go when it returns.
 */
@Composable
private fun PhoneCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // The phone's memory full (LOGIKA §7, SPEC §5.18): first, as nothing comes in until it is fixed; gone when there is room again (read on every return)
    val app = context.applicationContext as MessagesApplication
    val memoryFull by app.memoryFull.collectAsStateWithLifecycle()
    // Asked off the main thread (the storage service is a binder call; review)
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose { }
    }
    LaunchedEffect(memoryFull, resumed) {
        if (memoryFull && withContext(Dispatchers.IO) { hasRoom(context) }) {
            app.memoryFull.value = false
            MessageNotifications.cancelMemoryFull(context)
        }
    }
    if (memoryFull) {
        ProblemCard(R.drawable.ic_storage, stringResource(R.string.title_memory_full), stringResource(R.string.msg_memory_full), modifier, action = stringResource(R.string.button_free_space), onAction = {
            runCatching { context.startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
        })
        return
    }
    val signals by remember(context) { PhoneStateWatcher(context.applicationContext).signals() }.collectAsStateWithLifecycle(null)
    when (signals?.let(PhoneProblems::of)) {
        PhoneProblem.NO_SIM -> ProblemCard(R.drawable.ic_no_sim, stringResource(R.string.title_no_sim), stringResource(R.string.msg_no_sim), modifier)
        PhoneProblem.SIM_LOCKED -> ProblemCard(R.drawable.ic_lock, stringResource(R.string.title_sim_locked), stringResource(R.string.msg_sim_locked), modifier)
        PhoneProblem.AIRPLANE -> ProblemCard(
            R.drawable.ic_airplanemode_active,
            stringResource(R.string.title_airplane_mode),
            stringResource(R.string.msg_wait_for_service),
            modifier,
            action = stringResource(R.string.button_open_settings),
            onAction = { openAirplaneSettings(context) },
        )
        PhoneProblem.NO_SERVICE -> ProblemCard(R.drawable.ic_signal_cellular_off, stringResource(R.string.title_no_service), stringResource(R.string.msg_wait_for_service), modifier)
        null -> Unit
    }
}

/** Room again for messages: anything that can be had above the system's own low reserve (`getAllocatableBytes` takes it off already; review: an own 10 % kept the card on a phone with gigabytes free), cached data the system would clear counting. */
private fun hasRoom(context: Context): Boolean = runCatching {
    val storage = context.getSystemService(android.os.storage.StorageManager::class.java) ?: return@runCatching false
    storage.getAllocatableBytes(android.os.storage.StorageManager.UUID_DEFAULT) > 0
}.getOrDefault(false)

/** The system's connectivity panel, else its airplane mode page (Dialer's). */
private fun openAirplaneSettings(context: Context) {
    for (action in listOf(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.ACTION_AIRPLANE_MODE_SETTINGS)) {
        try {
            context.startActivity(Intent(action))
            return
        } catch (_: ActivityNotFoundException) {
            // Not on this phone: the next one
        }
    }
}

/** The Blocked folder's menu (SPEC §5.11): Empty folder, in the error color. */
@Composable
private fun EmptyFolderMenu(onEmpty: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.content_description_more), { open = true })
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.button_empty_folder), maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(0, 1).shape,
                    onClick = {
                        open = false
                        onEmpty()
                    },
                )
            }
        }
    }
}

/** What the Blocked folder is (SPEC §5.11), and that messages older than 30 days go when that is on. */
@Composable
private fun BlockedNote(model: ConversationListViewModel) {
    val removeOld by model.removeOld.collectAsStateWithLifecycle(true)
    Text(
        stringResource(if (removeOld) R.string.msg_blocked_folder_note_removed else R.string.msg_blocked_folder_note),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** The rule that caught a conversation, as the Blocked folder's rows and the conversation's card say it: "unknown senders", "prefix +44", "word „win”". */
@Composable
fun ruleName(rule: RuleReason): String {
    val locale = LocalConfiguration.current.locales[0]
    return when (rule) {
        RuleReason.Unknown -> stringResource(R.string.label_rule_reason_unknown)
        RuleReason.Name -> stringResource(R.string.label_rule_reason_names)
        RuleReason.ShortCode -> stringResource(R.string.label_rule_reason_short_codes)
        is RuleReason.Prefix -> stringResource(R.string.label_rule_reason_prefix, RulePrefixes.format(rule.prefix))
        is RuleReason.Country -> stringResource(R.string.label_rule_reason_country, PhoneNumbers.country(rule.region, locale).name)
        is RuleReason.Word -> stringResource(R.string.label_rule_reason_word, rule.word)
    }
}
