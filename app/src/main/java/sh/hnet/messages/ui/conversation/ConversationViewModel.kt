package sh.hnet.messages.ui.conversation

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.model.Box
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.ConversationLayout
import sh.hnet.messages.notify.MessageNotifications

/**
 * One conversation as the screen shows it.
 *
 * @param addresses The other participants
 * @param people Their contacts by address
 * @param items Day separators and bubbles, oldest first
 * @param more Older messages exist beyond [items]
 */
data class ConversationState(
    val loaded: Boolean = false,
    val addresses: List<String> = emptyList(),
    val people: Map<String, Person> = emptyMap(),
    val items: List<ConversationItem> = emptyList(),
    val more: Boolean = false,
    val messageCount: Int = 0,
) {
    val group: Boolean get() = addresses.size > 1
}

/**
 * A conversation's messages (SPEC §5.3.2): the newest [PAGE] first, 50 more each time the screen nears the oldest one shown, read again after every change of the messages or the contacts. While the screen is resumed its received messages are marked read and its notification goes.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ConversationViewModel(application: Application, private val threadId: Long) : AndroidViewModel(application) {
    private val app = application as MessagesApplication
    private val limit = MutableStateFlow(PAGE)
    private val visible = MutableStateFlow(false)
    private var last = ConversationState()

    val state: StateFlow<ConversationState> = merge(app.store.changes, app.people.changes).debounce(200).onStart { emit(Unit) }
        .combine(limit) { _, limit -> limit }
        .combine(app.preferences.display) { limit, _ -> limit }
        .mapLatest { limit -> read(limit) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConversationState())

    private fun read(limit: Int): ConversationState = try {
        val addresses = app.store.participants(threadId)
        val people = addresses.mapNotNull { address -> app.people.of(address)?.let { address to it } }.toMap()
        val page = app.store.messages(threadId, limit, addresses.size > 1)
        if (visible.value && page.messages.any { it.box == Box.INBOX && !it.read }) markRead()
        ConversationState(true, addresses, people, ConversationLayout.items(page.messages, ZoneId.systemDefault(), addresses.size > 1), page.more, page.messages.size).also { last = it }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The role taken away, or a provider that fails to answer: what was read last stays; the log names the failure (no content)
        Log.w(TAG, "Couldn't read the conversation", e)
        last.copy(loaded = true)
    }

    /** The screen nears the oldest message shown: 50 more, when there are more. */
    fun loadMore() {
        // Once per page: only when the page asked for last has arrived (the separators don't count)
        if (state.value.more && state.value.messageCount >= limit.value) limit.value += PAGE
    }

    /** The screen resumed ([on]) or left: while resumed, new messages are read at once and notify nothing (SPEC §5.12). */
    fun setVisible(on: Boolean) {
        if (!on) release()
        visible.value = on
        if (on) {
            app.visibleThread.value = threadId
            markRead()
        }
    }

    /** Only the screen that said it is visible takes it back: Details shares the thread but never shows its messages. */
    private fun release() {
        if (visible.value && app.visibleThread.value == threadId) app.visibleThread.value = null
    }

    private fun markRead() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                app.store.markRead(threadId)
            } catch (_: Exception) {
                // Without the role nothing can be marked; the list shows its card
            }
            MessageNotifications.cancelConversation(app, threadId)
        }
    }

    override fun onCleared() = release()

    companion object {
        private const val TAG = "Conversation"
        const val PAGE = 50
    }
}
