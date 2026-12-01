package sh.hnet.messages.ui.list

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.ConversationSim
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.model.Conversation
import sh.hnet.messages.model.RememberedSim
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.SimChoice
import sh.hnet.messages.model.Snippet
import sh.hnet.messages.model.Snippets
import sh.hnet.messages.model.Who
import sh.hnet.messages.phone.Access

/**
 * One row of the list (SPEC §5.2.1), with its names already looked up.
 *
 * @param people The participants' contacts by address
 * @param member The name of the group member [snippet] names, when it does
 */
data class ConversationRow(val conversation: Conversation, val people: Map<String, Person>, val snippet: Snippet, val member: String?, val sim: String? = null)

sealed interface ListState {
    data object Loading : ListState

    /** Not the default messaging app: nothing is read (SPEC §2.1). */
    data object NoRole : ListState

    data class Ready(val rows: List<ConversationRow>) : ListState
}

/**
 * The conversation list: read from the provider when someone looks, again after every change of the messages or the contacts (debounced 300 ms), and when access may have changed (back on screen).
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ConversationListViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MessagesApplication

    /** Bumped when the screen comes back: the role may have been given or taken meanwhile. */
    private val access = MutableStateFlow(0)

    /** Rows read last, kept through a read that fails. */
    private var last: ListState.Ready? = null

    val state: StateFlow<ListState> = access.flatMapLatest {
        if (!Access.isDefaultSmsApp(app)) return@flatMapLatest flowOf(ListState.NoRole)
        merge(app.store.changes, app.people.changes).debounce(300).onStart { emit(Unit) }
            .combine(app.preferences.display) { _, _ -> }
            .combine(app.drafts.observeAll()) { _, drafts -> drafts.associate { it.threadId to it.text.ifBlank { it.subject?.takeIf(String::isNotBlank) ?: if (it.attachments.isNotEmpty()) MMS_DRAFT else "" } } }
            // Two SIMs: each conversation's SIM by name (SPEC §5.2.1), its remembered one else its newest message's
            .combine(app.simList) { drafts, sims -> drafts to sims }
            .combine(app.database.sims().observeAll().catch { emit(emptyList()) }) { (drafts, sims), remembered -> Triple(drafts, sims, remembered.associateBy { it.addresses }) }
            .mapLatest { (drafts, sims, remembered) -> read(drafts, sims, remembered) }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListState.Loading)

    private fun read(drafts: Map<Long, String>, sims: List<Sim>, remembered: Map<String, ConversationSim>): ListState = try {
        val rows = app.store.conversations().map { conversation ->
            val people = conversation.addresses.mapNotNull { address -> app.people.of(address)?.let { address to it } }.toMap()
            val snippet = Snippets.of(conversation.latest, conversation.group, drafts[conversation.threadId])
            val member = (snippet as? Snippet.Content)?.who?.let { it as? Who.Member }?.address?.let { address ->
                (people[address] ?: app.people.of(address))?.let { it.given ?: it.name.substringBefore(' ') }
            }
            val sim = if (sims.size < 2) {
                null
            } else {
                remembered[Conversations.key(conversation.addresses)]?.let { SimChoice.resolve(RememberedSim(it.subId, it.slot, it.name), sims) }?.name
                    ?: sims.firstOrNull { it.subId == conversation.latest.subId }?.name
            }
            ConversationRow(conversation, people, snippet, member, sim)
        }
        ListState.Ready(rows).also { last = it }
    } catch (e: SecurityException) {
        // The role (and its permissions) taken away while the app ran
        Log.w(TAG, "No access to the messages: ${e.message}")
        ListState.NoRole
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A provider that fails to answer: what was read last stays, else an empty list; the log names the failure (the provider's message, no content)
        Log.w(TAG, "Couldn't read the conversations", e)
        last ?: ListState.Ready(emptyList())
    }

    fun refreshAccess() {
        access.value++
    }

    private companion object {
        const val TAG = "ConversationList"
    }
}

/** A draft of attachments alone, on the list: what it is (the same word in every language). */
private const val MMS_DRAFT = "MMS"
