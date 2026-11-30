@file:OptIn(ExperimentalMaterial3Api::class)

package sh.hnet.messages.ui.conversation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.messages.R
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Box as MessageBox
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.Message
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.Transport
import sh.hnet.messages.phone.Region
import sh.hnet.messages.ui.components.ConfirmDestructiveDialog
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.boldNamesResource
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.components.dayLabel
import sh.hnet.messages.ui.components.firstName

/**
 * A conversation (SPEC §5.3, §5.4, boards 03–07): the top bar with the participants (opening Details) and Call for a single number, the messages newest at the bottom with their groups and days, older ones read as it scrolls up; the composer for one participant who can be answered (a sender name shows its note instead). A long press starts the selection: its bar and floating toolbar take the top bar's and the composer's places.
 *
 * @param onDelete Deletes messages (keys) with Undo; the shell's snackbar says [String]
 */
@Composable
fun ConversationScreen(model: ConversationViewModel, onBack: () -> Unit, onOpenDetails: () -> Unit, onMessageNumber: (String) -> Unit, onDelete: (Set<String>, String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val composer by model.composer.collectAsStateWithLifecycle()
    val stillNoService by model.stillNoService.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lastFirst = LocalLastFirst.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbars = LocalSnackbars.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(model) {
        model.setVisible(true)
        onPauseOrDispose { model.setVisible(false) }
    }
    // The selection (SPEC §5.3.6), by key; Back leaves it first
    var selectedKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // Select all: every message, also those read after it was tapped (the rest of the conversation is read for it)
    var allSelected by rememberSaveable { mutableStateOf(false) }
    val messages = remember(state.items) { state.items.filterIsInstance<ConversationItem.Bubble>().associate { it.key to it.message } }
    // Messages gone meanwhile (deleted, here or elsewhere) leave the selection
    val selected = if (allSelected) messages.values.toList() else selectedKeys.mapNotNull { messages[it] }
    val selecting = selected.isNotEmpty()
    val clearSelection = {
        selectedKeys = emptyList()
        allSelected = false
    }
    BackHandler(enabled = selecting) { clearSelection() }
    var details by remember { mutableStateOf<Message?>(null) }
    var askDelete by remember { mutableStateOf<Set<String>?>(null) }

    val single = state.addresses.singleOrNull()
    val title = conversationTitle(context, state.addresses, state.people, lastFirst)
    val subtitle = when {
        state.group -> stringResource(R.string.label_people_count, state.addresses.size)
        single != null && Addresses.kind(single) == AddressKind.NAME -> stringResource(R.string.label_cant_reply)
        single != null && state.people[single] == null && Addresses.kind(single) == AddressKind.NUMBER -> {
            val region = Region.of(context)
            if (PhoneNumbers.isForeign(single, region)) PhoneNumbers.countryName(single, region, locale) else null
        }
        else -> null
    }
    val noApp = stringResource(R.string.msg_no_app_for_link)
    val deletedOne = stringResource(R.string.msg_message_deleted)
    val deletedMany = stringResource(R.string.msg_messages_deleted)
    val copy: (List<Message>) -> Unit = { chosen ->
        // No snackbar: the system shows its own confirmation of a copy
        scope.launch { clipboard.setClipEntry(ClipEntry(copyClip(joinedText(chosen)))) }
    }
    val delete: (Set<String>) -> Unit = { keys ->
        onDelete(keys, if (keys.size == 1) deletedOne else deletedMany.format(keys.size))
    }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Column(
        Modifier
            .fillMaxSize()
            .nestedScroll(scroll.nestedScrollConnection)
            // The composer rides above the keyboard; without it, above the navigation bar
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)),
    ) {
        if (selecting) {
            SelectionBar(
                selected.size,
                allSelected,
                onClose = { clearSelection() },
                onSelectAll = {
                    if (allSelected) {
                        clearSelection()
                    } else {
                        allSelected = true
                        model.loadAll()
                    }
                },
            )
        } else {
            TopAppBar(
                navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.clickable(enabled = state.loaded, onClick = onOpenDetails),
                    ) {
                        ConversationAvatar(state.addresses, state.people, 40.dp)
                        Column {
                            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                            subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                },
                actions = {
                    if (single != null && Addresses.canCall(single)) {
                        TooltipIconButton(R.drawable.ic_call, stringResource(R.string.button_call), {
                            if (!Intents.dial(context, single)) scope.launch { snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) }
                        })
                    }
                },
                scrollBehavior = scroll,
            )
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // 75 % of the width, at most 480 dp (SPEC §4.1)
            val bubbleWidth = min(maxWidth * 0.75f, 480.dp)
            if (state.loaded && state.items.isEmpty()) {
                Text(
                    stringResource(R.string.msg_no_messages),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                Messages(
                    state,
                    bubbleWidth,
                    selected.mapTo(HashSet()) { it.key },
                    stillNoService,
                    onMoreNeeded = model::loadMore,
                    onMessageNumber = onMessageNumber,
                    onTap = { message ->
                        when {
                            selecting -> {
                                // Out of Select all: the others stay selected
                                if (allSelected) {
                                    selectedKeys = messages.keys.toList() - message.key
                                    allSelected = false
                                } else {
                                    selectedKeys = if (message.key in selectedKeys) selectedKeys - message.key else selectedKeys + message.key
                                }
                                false
                            }
                            // A failed SMS goes again with a tap (SPEC §5.3.4)
                            // A waiting one goes at once rather than at its next try
                            (message.box == MessageBox.FAILED || message.box == MessageBox.QUEUED) && message.transport == Transport.SMS -> {
                                model.retry(message.id)
                                false
                            }
                            else -> true
                        }
                    },
                    onLongPress = { message -> if (!allSelected && message.key !in selectedKeys) selectedKeys = selectedKeys + message.key },
                )
            }
        }
        when {
            selecting -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                SelectionToolbar(
                    selected,
                    onCopy = {
                        copy(selected)
                        clearSelection()
                    },
                    onShare = {
                        shareText(context, joinedText(selected))
                        clearSelection()
                    },
                    onDetails = { details = selected.singleOrNull() },
                    onRetry = {
                        selected.singleOrNull()?.let { model.retry(it.id) }
                        clearSelection()
                    },
                    onDelete = {
                        val keys = selected.map { it.key }.toSet()
                        // One goes at once with Undo; several are asked first (SPEC §5.3.6)
                        if (keys.size == 1) {
                            delete(keys)
                            clearSelection()
                        } else {
                            askDelete = keys
                        }
                    },
                )
            }
            single != null && Addresses.kind(single) == AddressKind.NAME -> CantReplyNote(title)
            state.canWrite -> Composer(model.field, composer, onSend = model::send)
        }
    }

    details?.let { message ->
        MessageDetailsSheet(
            message,
            state.addresses,
            state.people,
            meta = model::meta,
            onRetry = {
                model.retry(message.id)
                details = null
                clearSelection()
            },
            onCopy = {
                copy(listOf(message))
                details = null
            },
            onDismiss = { details = null },
        )
    }
    askDelete?.let { keys ->
        ConfirmDestructiveDialog(
            R.drawable.ic_delete,
            stringResource(R.string.title_delete_messages, keys.size),
            AnnotatedString(stringResource(R.string.msg_delete_messages)),
            stringResource(R.string.button_delete),
            onConfirm = {
                delete(keys)
                askDelete = null
                clearSelection()
            },
            onDismiss = { askDelete = null },
        )
    }
}

/**
 * @param onTap A bubble tapped: returns true when it should show its own meta line (not in the selection, nothing else to do)
 */
@Composable
private fun Messages(
    state: ConversationState,
    bubbleWidth: Dp,
    selected: Set<String>,
    stillNoService: Set<Long>,
    onMoreNeeded: () -> Unit,
    onMessageNumber: (String) -> Unit,
    onTap: (Message) -> Boolean,
    onLongPress: (Message) -> Unit,
) {
    val list = rememberLazyListState()
    // Newest first in a list drawn from the bottom: the conversation opens at its newest message and stays anchored there
    val rows = remember(state.items) { state.items.asReversed() }
    // Read from the list's own layout (state), so it follows each page as it arrives
    val nearOldest by remember {
        derivedStateOf {
            val info = list.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - PREFETCH
        }
    }
    LaunchedEffect(nearOldest, rows.size) { if (nearOldest) onMoreNeeded() }
    // A message of one's own just sent: the list goes back to the newest, where it shows
    val newest = rows.firstOrNull { it is ConversationItem.Bubble }?.key
    LaunchedEffect(newest) {
        val message = (rows.firstOrNull { it is ConversationItem.Bubble } as? ConversationItem.Bubble)?.message
        if (message != null && message.own && list.firstVisibleItemIndex <= 2) list.animateScrollToItem(0)
    }
    // The bubble tapped last shows its own meta line for 4 s (SPEC §4.1)
    var revealed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revealed) {
        if (revealed != null) {
            delay(4_000)
            revealed = null
        }
    }
    LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize()) {
        item(key = "end", contentType = "end") { Spacer(Modifier.size(12.dp)) }
        items(rows, key = { it.key }, contentType = { if (it is ConversationItem.Day) "day" else "bubble" }) { item ->
            when (item) {
                is ConversationItem.Day -> DaySeparator(item)
                is ConversationItem.Bubble -> {
                    val sender = item.message.sender?.let { state.people[it] }
                    val senderName = item.message.sender?.let { address -> sender?.let(::firstName) ?: Addresses.tail(address) }
                    BubbleRow(
                        item,
                        state.group,
                        sender,
                        senderName,
                        bubbleWidth,
                        revealed = revealed == item.key,
                        selected = item.key in selected,
                        stillNoService = item.message.transport == Transport.SMS && item.message.id in stillNoService,
                        onTap = { if (onTap(item.message)) revealed = item.key },
                        onLongPress = { onLongPress(item.message) },
                        onMessageNumber = onMessageNumber,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

/** A day's name in the middle, without lines (SPEC §4.1); 16 dp around it. */
@Composable
private fun DaySeparator(item: ConversationItem.Day) {
    Text(
        dayLabel(item.day),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
    )
}

/** A sender name can't be answered (SPEC §5.3.8): the note stands where the composer would. */
@Composable
private fun CantReplyNote(name: String) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(boldNamesResource(R.string.msg_cant_reply, name), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** How close to the oldest message shown the next page is read. */
private const val PREFETCH = 20
