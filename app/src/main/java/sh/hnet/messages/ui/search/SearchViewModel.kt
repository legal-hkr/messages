package sh.hnet.messages.ui.search

import android.app.Application
import android.util.Log
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.DeleteQueue
import sh.hnet.messages.model.Conversation
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.Search
import sh.hnet.messages.phone.Region
import sh.hnet.messages.provider.FoundMessage
import sh.hnet.messages.provider.MessageSearch
import sh.hnet.messages.ui.components.conversationTitle

/** A conversation whose name or number matched: its [title] as the list shows it, [range] the match in it (null for a number matched elsewhere). */
data class FoundConversation(val conversation: Conversation, val people: Map<String, Person>, val title: String, val range: IntRange?)

/**
 * What the search shows (SPEC §5.9): nothing before typing; then the matching conversations and messages.
 *
 * @param scopeName The conversation searched in, by its name (the chip), or null for all
 * @param threads Every conversation's participants, for a message's avatar and sender
 * @param more Older messages may match beyond those shown
 */
data class SearchState(
    val query: String = "",
    val done: Boolean = false,
    val scopeName: String? = null,
    val conversations: List<FoundConversation> = emptyList(),
    val messages: List<FoundMessage> = emptyList(),
    val threads: Map<Long, List<String>> = emptyMap(),
    val people: Map<String, Person> = emptyMap(),
    val more: Boolean = false,
)

/**
 * Searching the messages (SPEC §5.9, the family's search: a field in place of the top bar): as the user types (200 ms), the conversations by name and number, then the messages by their text, newest first, 50 more as the list nears its end. In one conversation ([scope], from its menu) only its messages; the chip takes it away. Read again when the messages change; nothing kept.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class SearchViewModel(application: Application, scope: Long?) : AndroidViewModel(application) {
    private val app = application as MessagesApplication
    private val search = MessageSearch(application)

    val field = TextFieldState()

    /** The conversation searched in, or null for all. */
    val scope = MutableStateFlow(scope)

    /** How many messages are shown, for the query and scope they were asked for: a new query or scope starts at one page again (review). */
    private data class Paging(val query: String, val scope: Long?, val limit: Int)

    private val paging = MutableStateFlow(Paging("", null, PAGE))

    /** Every conversation with its title, read once and again only when the messages, the contacts or the name order change – not per keystroke (review). */
    private val conversations: StateFlow<List<Titled>?> = combine(
        merge(app.store.changes, app.people.changes).debounce(300).onStart { emit(Unit) },
        app.preferences.display.map { it.lastFirst }.distinctUntilChanged(),
    ) { _, lastFirst -> lastFirst }
        .mapLatest { lastFirst -> readConversations(lastFirst) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private class Titled(val conversation: Conversation, val people: Map<String, Person>, val title: String)

    private fun readConversations(lastFirst: Boolean): List<Titled> = try {
        app.store.conversations().map { conversation ->
            val known = conversation.addresses.mapNotNull { a -> app.people.of(a)?.let { a to it } }.toMap()
            Titled(conversation, known, conversationTitle(app, conversation.addresses, known, lastFirst))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the conversations: ${e.javaClass.simpleName}")
        emptyList()
    }

    val state: StateFlow<SearchState> = combine(
        snapshotFlow { field.text.toString() }.debounce(200).distinctUntilChanged(),
        this.scope,
        paging,
        app.deletes.hidden,
        conversations.filterNotNull(),
    ) { query, scope, paging, hidden, conversations ->
        val q = query.trim()
        Inputs(q, scope, if (paging.query == q && paging.scope == scope) paging.limit else PAGE, hidden, conversations)
    }
        // The messages too change the results, not only the conversations' list
        .combine(app.store.changes.debounce(300).onStart { emit(Unit) }) { inputs, _ -> inputs }
        .mapLatest { inputs -> find(inputs) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchState())

    private class Inputs(val query: String, val scope: Long?, val limit: Int, val hidden: Set<String>, val conversations: List<Titled>)

    private suspend fun find(inputs: Inputs): SearchState = try {
        val threads = inputs.conversations.associate { it.conversation.threadId to it.conversation.addresses }
        val people = HashMap<String, Person>()
        inputs.conversations.forEach { people.putAll(it.people) }
        fun person(address: String): Person? = people[address] ?: app.people.of(address)?.also { people[address] = it }
        // The chip's name; a conversation the list doesn't have (a draft alone) by its participants
        val scopeName = inputs.scope?.let { id ->
            inputs.conversations.firstOrNull { it.conversation.threadId == id }?.title ?: app.store.participants(id).takeIf { it.isNotEmpty() }?.let { addresses ->
                conversationTitle(app, addresses, addresses.mapNotNull { a -> person(a)?.let { a to it } }.toMap(), app.preferences.display.first().lastFirst)
            }
        }
        if (inputs.query.isEmpty()) {
            SearchState(scopeName = scopeName)
        } else {
            val hiddenThreads = inputs.hidden.filter { it.startsWith(DeleteQueue.THREAD) }.mapNotNull { it.removePrefix(DeleteQueue.THREAD).toLongOrNull() }.toSet()
            // Conversations only when searching all of them, the first few (review: "a" listed thousands, the messages out of reach)
            val region = Region.of(app)
            val foundConversations = if (inputs.scope != null) emptyList() else inputs.conversations.asSequence()
                .filter { it.conversation.threadId !in hiddenThreads }
                .mapNotNull { titled ->
                    val inTitle = Search.findText(titled.title, inputs.query)
                    val byNumber = inTitle == null && Search.isNumberQuery(inputs.query) && titled.conversation.addresses.any { Search.findNumber(it, inputs.query, PhoneNumbers.countryCode(region), PhoneNumbers.trunkPrefix(region)) != null }
                    if (inTitle != null || byNumber) FoundConversation(titled.conversation, titled.people, titled.title, inTitle) else null
                }
                .take(MAX_CONVERSATIONS)
                .toList()
            val messages = search.find(inputs.query, inputs.scope, inputs.limit + 1, inputs.hidden, hiddenThreads)
            messages.forEach { found -> threads[found.threadId]?.forEach { person(it) }; found.sender?.let { person(it) } }
            SearchState(inputs.query, done = true, scopeName, foundConversations, messages.take(inputs.limit), threads, people, more = messages.size > inputs.limit)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't search: ${e.javaClass.simpleName}")
        SearchState(inputs.query, done = true)
    }

    /** The list nears its end: 50 more, for the query shown. */
    fun more() {
        val shown = state.value
        if (!shown.more) return
        val now = paging.value
        paging.value = if (now.query == shown.query && now.scope == scope.value) now.copy(limit = now.limit + PAGE) else Paging(shown.query, scope.value, PAGE * 2)
    }

    fun clear() {
        field.clearText()
    }

    /** The chip taken away: every conversation. */
    fun searchAll() {
        scope.value = null
    }

    private companion object {
        const val TAG = "Search"
        const val PAGE = 50

        /** Conversations found by name or number, at most. */
        const val MAX_CONVERSATIONS = 10
    }
}
