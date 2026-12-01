@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.provider.FoundMessage
import sh.hnet.messages.ui.components.AddressAvatar
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.EmptyState
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.firstName
import sh.hnet.messages.ui.components.formatAddress
import sh.hnet.messages.ui.components.listTime

/** Search in one conversation (SPEC §5.9, from its menu): the field and the results with the conversation's chip, which taken away searches all. */
@Composable
fun SearchScreen(threadId: Long, onBack: () -> Unit, onOpenConversation: (Long) -> Unit, onOpenAt: (Long, String) -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val model: SearchViewModel = viewModel { SearchViewModel(app, threadId) }
    val state by model.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        SearchField(model.field, onClose = onBack, onClear = model::clear)
        SearchResults(state, onSearchAll = model::searchAll, onOpenConversation = onOpenConversation, onOpenMessage = { onOpenAt(it.threadId, it.key) }, onMore = model::more)
    }
}

/**
 * The search field in place of the top bar (the family's, Contacts' and Music's): a pill with the arrow that closes the search at the start and Clear at the end once there is text. The keyboard opens with it.
 */
@Composable
fun SearchField(field: TextFieldState, onClose: () -> Unit, onClear: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    // The keyboard once, when the search opens – not again on coming back from a result (review)
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (opened) return@LaunchedEffect
        opened = true
        focus.requestFocus()
        keyboard?.show()
    }
    val typed by remember { derivedStateOf { field.text.isNotEmpty() } }
    // The input alone: a collapsed SearchBar takes no typing (it hands that to its expanded form), so the field carries the bar's container itself
    SearchBarDefaults.InputField(
        textFieldState = field,
        searchBarState = rememberSearchBarState(),
        onSearch = { keyboard?.hide() },
        placeholder = { Text(stringResource(R.string.hint_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onClose) },
        trailingIcon = if (typed) {
            { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_clear), onClear) }
        } else {
            null
        },
        colors = SearchBarDefaults.inputFieldColors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
            .focusRequester(focus),
    )
}

/**
 * The results (SPEC §5.9): the scope's chip "In conversation: Anna" (×: all of them); before typing, what is searched; then Conversations (as the list's rows, the match marked) and Messages (avatar, sender or "You", the date, two lines around the match, marked on `primaryContainer`), headed as the list's parts, newest first, 50 more near the end. No results: "No results (xq7)."
 */
@Composable
fun SearchResults(state: SearchState, onSearchAll: () -> Unit, onOpenConversation: (Long) -> Unit, onOpenMessage: (FoundMessage) -> Unit, onMore: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    // Scrolling the results puts the keyboard away
    LaunchedEffect(listState.isScrollInProgress) { if (listState.isScrollInProgress) keyboard?.hide() }
    val nearEnd by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= listState.layoutInfo.totalItemsCount - 10 } == true } }
    LaunchedEffect(nearEnd, state.messages.size) { if (nearEnd) onMore() }
    // A new query starts at the top (review)
    LaunchedEffect(state.query) { if (listState.firstVisibleItemIndex > 0) listState.scrollToItem(0) }
    Column(Modifier.fillMaxSize()) {
        state.scopeName?.let { name ->
            InputChip(
                selected = true,
                onClick = onSearchAll,
                label = { Text(stringResource(R.string.label_in_conversation, name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.content_description_search_all), modifier = Modifier.size(InputChipDefaults.IconSize)) },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        when {
            state.query.isEmpty() -> EmptyState(R.drawable.ic_search, stringResource(R.string.msg_search_scope), Modifier.imePadding())
            state.done && state.conversations.isEmpty() && state.messages.isEmpty() -> EmptyState(R.drawable.ic_search_off, stringResource(R.string.msg_no_results, state.query), Modifier.imePadding())
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                if (state.conversations.isNotEmpty()) {
                    item(key = "header-conversations", contentType = "header") { Header(stringResource(R.string.title_conversations)) }
                    items(state.conversations, key = { "c" + it.conversation.threadId }, contentType = { "conversation" }) { found ->
                        ConversationResult(found, onClick = { onOpenConversation(found.conversation.threadId) })
                    }
                }
                if (state.messages.isNotEmpty()) {
                    if (state.conversations.isNotEmpty()) item(key = "header-messages", contentType = "header") { Header(stringResource(R.string.title_messages)) }
                    items(state.messages, key = { it.key }, contentType = { "message" }) { found ->
                        MessageResult(found, state, onClick = { onOpenMessage(found) })
                    }
                }
                item(key = "bottom", contentType = "inset") { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
            }
        }
    }
}

@Composable
private fun Header(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** A conversation found by name or number: as a list row, the name's match marked as Contacts' and Dialer's. */
@Composable
private fun ConversationResult(found: FoundConversation, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        ConversationAvatar(found.conversation.addresses, found.people, 48.dp)
        Text(marked(found.title, found.range, background = false), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(listTime(found.conversation.latest.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A message found by its text (SPEC §5.9): 40 dp avatar, who sent it ("You" for one's own) and when, two lines of its text around the match. */
@Composable
private fun MessageResult(found: FoundMessage, state: SearchState, onClick: () -> Unit) {
    val context = LocalContext.current
    val addresses = state.threads[found.threadId].orEmpty()
    val from = found.sender ?: addresses.singleOrNull()
    val who = when {
        found.own -> stringResource(R.string.label_you)
        from != null -> state.people[from]?.let { if (addresses.size > 1) firstName(it) else it.name } ?: formatAddress(context, from)
        else -> ""
    }
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (!found.own && from != null) AddressAvatar(from, state.people[from], 40.dp) else ConversationAvatar(addresses, addresses.mapNotNull { a -> state.people[a]?.let { a to it } }.toMap(), 40.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(who, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(listTime(found.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val (text, range) = around(found.text, found.range)
            Text(marked(text, range, background = true), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The text from a little before the match (SPEC §5.9: the snippet centred on it), one line, with the match's place in what is left. */
private fun around(text: String, range: IntRange): Pair<String, IntRange> {
    // One line: every line break a space, the length kept
    val flat = text.map { if (it == '\n' || it == '\r' || it == '\u2028' || it == '\u2029') ' ' else it }.joinToString("")
    var start = (range.first - BEFORE).coerceAtLeast(0).let { from -> if (from == 0) 0 else flat.indexOf(' ', from).takeIf { it in from until range.first }?.plus(1) ?: from }
    // Not in the middle of a character made of two (an emoji; review)
    if (start > 0 && start < flat.length && flat[start].isLowSurrogate()) start--
    val shown = (if (start > 0) "…" else "") + flat.substring(start)
    val shift = start - (if (start > 0) 1 else 0)
    return shown to (range.first - shift)..(range.last - shift)
}

private const val BEFORE = 24

/** [text] with [range] marked: Medium weight in primary, on `primaryContainer` too for a message's text (SPEC §5.9). */
@Composable
private fun marked(text: String, range: IntRange?, background: Boolean): AnnotatedString {
    if (range == null || range.first < 0 || range.last >= text.length) return AnnotatedString(text)
    val colors = MaterialTheme.colorScheme
    val style = if (background) SpanStyle(background = colors.primaryContainer, color = colors.onPrimaryContainer, fontWeight = FontWeight.Medium) else SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)
    return buildAnnotatedString {
        append(text.substring(0, range.first))
        withStyle(style) { append(text.substring(range.first, range.last + 1)) }
        append(text.substring(range.last + 1))
    }
}
