@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalCoroutinesApi::class, FlowPreview::class)

package sh.hnet.messages.ui.share

import androidx.core.net.toUri
import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.data.DeleteQueue
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Conversation
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.Search
import sh.hnet.messages.phone.Access
import sh.hnet.messages.phone.Region
import sh.hnet.messages.share.Shared
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.EmptyState
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.components.listTime
import sh.hnet.messages.ui.list.SectionHeader
import sh.hnet.messages.ui.search.SearchField
import sh.hnet.messages.ui.welcome.AccessCards
import sh.hnet.messages.ui.welcome.rememberAccess

/** A conversation "Send to" offers: its people and its title as the list shows it. */
class ShareTarget(val conversation: Conversation, val people: Map<String, Person>, val title: String)

/** What "Send to" shows: null while reading; the conversations, newest first, narrowed by the search. */
data class ShareState(val ready: Boolean = false, val targets: List<ShareTarget> = emptyList())

/**
 * The conversations "Send to" offers (SPEC §5.16): every one that can be written to – not a sender name's, not one in the Blocked folder, not one being deleted –, newest first, narrowed as the user types (the family's search: names and numbers, Polish letters or not).
 */
class ShareViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MessagesApplication

    val field = TextFieldState()

    /** Bumped when the screen comes back: the role may have been given meanwhile. */
    private val access = MutableStateFlow(0)

    private val all: StateFlow<List<ShareTarget>?> = combine(
        merge(app.store.changes, app.people.changes).debounce(300).onStart { emit(Unit) },
        app.preferences.display.map { it.lastFirst }.distinctUntilChanged(),
        access,
    ) { _, lastFirst, _ -> lastFirst }
        .mapLatest { lastFirst -> read(lastFirst) }
        .combine(app.database.flags().observeAll().catch { emit(emptyList()) }) { targets, flags ->
            val caught = flags.filter { it.caught }.mapTo(HashSet()) { it.addresses }
            targets?.filter { Conversations.key(it.conversation.addresses) !in caught }
        }
        .combine(app.deletes.hidden) { targets, hidden -> targets?.filter { DeleteQueue.thread(it.conversation.threadId) !in hidden } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<ShareState> = combine(all, snapshotFlow { field.text.toString().trim() }.debounce(150).distinctUntilChanged()) { targets, query ->
        when {
            targets == null -> ShareState()
            query.isEmpty() -> ShareState(true, targets)
            else -> {
                val region = Region.of(app)
                ShareState(true, targets.filter { target ->
                    Search.findText(target.title, query) != null ||
                        (Search.isNumberQuery(query) && target.conversation.addresses.any { Search.findNumber(it, query, PhoneNumbers.countryCode(region), PhoneNumbers.trunkPrefix(region)) != null })
                })
            }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShareState())

    fun refreshAccess() {
        access.value++
    }

    fun clear() {
        field.clearText()
    }

    private fun read(lastFirst: Boolean): List<ShareTarget>? = try {
        if (!Access.isDefaultSmsApp(app)) {
            emptyList()
        } else {
            app.store.conversations()
                // Only conversations that can be written to: a sender name can't be answered (SPEC §5.16 leaves them out)
                .filter { conversation -> conversation.addresses.isNotEmpty() && conversation.addresses.all(Addresses::canReply) }
                .map { conversation ->
                    val people = conversation.addresses.mapNotNull { a -> app.people.of(a)?.let { a to it } }.toMap()
                    ShareTarget(conversation, people, conversationTitle(app, conversation.addresses, people, lastFirst))
                }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the conversations: ${e.javaClass.simpleName}")
        emptyList()
    }

    private companion object {
        const val TAG = "Share"
    }
}

/**
 * "Send to" (SPEC §5.16, board 14 as the family's pages): Close and the title, the magnifier turning the bar into the family's search pill; a small preview of what came (up to three pictures, else the text's first line or the file's name) on surfaceContainer; New conversation; Recent with the conversations. A tap puts the content into that conversation's composer – never sent by itself. Also Forward's page (§5.3.6). Without the role the list's access card.
 */
@Composable
fun ShareScreen(shared: Shared, onClose: () -> Unit, onPick: (Long) -> Unit, onNewConversation: () -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val model: ShareViewModel = viewModel { ShareViewModel(app) }
    val state by model.state.collectAsStateWithLifecycle()
    val access = rememberAccess()
    LifecycleResumeEffect(Unit) {
        access.refresh()
        model.refreshAccess()
        onPauseOrDispose { }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    val closeSearch = {
        searching = false
        model.clear()
    }
    BackHandler(enabled = searching) { closeSearch() }
    BackHandler(enabled = !searching) { onClose() }
    val lastFirst = LocalLastFirst.current
    Column(Modifier.fillMaxSize()) {
        if (searching) {
            SearchField(model.field, onClose = closeSearch, onClear = model::clear)
        } else {
            TopAppBar(
                navigationIcon = { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.button_close), onClose) },
                title = { Text(stringResource(R.string.title_send_to), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                actions = {
                    if (access.state.role) TooltipIconButton(R.drawable.ic_search, stringResource(R.string.content_description_search), { searching = true })
                },
            )
        }
        if (!access.state.role) {
            AccessCards(access, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            EmptyState(R.drawable.ic_sms, stringResource(R.string.msg_list_needs_role))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (!searching) item(key = "preview", contentType = "preview") { SharedPreview(shared) }
            if (!searching) {
                item(key = "new", contentType = "row") {
                    TargetRow(onClick = onNewConversation, leading = {
                        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_chat), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }) {
                        Text(stringResource(R.string.title_new_conversation), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (state.targets.isNotEmpty()) item(key = "header", contentType = "header") { SectionHeader(stringResource(R.string.title_recent)) }
            }
            if (searching && state.ready && state.targets.isEmpty() && model.field.text.isNotBlank()) {
                item(key = "none", contentType = "empty") { EmptyState(R.drawable.ic_search_off, stringResource(R.string.msg_no_results, model.field.text.toString().trim()), Modifier.heightIn(min = 320.dp)) }
            }
            items(state.targets, key = { it.conversation.threadId }, contentType = { "row" }) { target ->
                TargetRow(onClick = { onPick(target.conversation.threadId) }, leading = { ConversationAvatar(target.conversation.addresses, target.people, 48.dp) }) {
                    Text(target.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listTime(target.conversation.latest.date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            item(key = "bottom", contentType = "inset") { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
}

/** A row of "Send to": 48 dp avatar, its lines, the list's row height and padding. */
@Composable
private fun TargetRow(onClick: () -> Unit, leading: @Composable () -> Unit, content: @Composable () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        leading()
        Column(Modifier.weight(1f)) { content() }
    }
}

/** What came (SPEC §5.16): up to three pictures, else the text's first line, else the file's name or "Files (3)", on surfaceContainer with 20 dp corners. */
@Composable
private fun SharedPreview(shared: Shared) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 64.dp.roundToPx() }
    // Null while read: nothing shows before the pictures are known (review: the file name flashed first). Whatever the provider can make a thumbnail of, the first three (the types aren't asked at the start)
    val thumbs by produceState<List<Bitmap>?>(null, shared) {
        value = withContext(Dispatchers.IO) {
            shared.items.asSequence().mapNotNull { item -> runCatching { context.contentResolver.loadThumbnail(item.uri.toUri(), Size(px, px), null) }.getOrNull() }.take(3).toList()
        }
    }
    val pictures = thumbs ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pictures.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pictures.forEach { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(6.dp))) }
                }
            }
            val line = shared.text?.lineSequence()?.firstOrNull { it.isNotBlank() }
            val files = shared.items.size - pictures.size
            when {
                line != null -> Text(line, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                pictures.isEmpty() && shared.items.size == 1 -> Text(fileName(shared), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                pictures.isEmpty() || files > 0 -> Text(stringResource(R.string.label_shared_files, shared.items.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A shared file's name, as its app gives it; its last path part otherwise. */
@Composable
private fun fileName(shared: Shared): String {
    val context = LocalContext.current
    val item = shared.items.first()
    val uri = item.uri.toUri()
    val name by produceState(item.name ?: uri.lastPathSegment.orEmpty(), uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: item.name ?: uri.lastPathSegment.orEmpty()
        }
    }
    return name
}

