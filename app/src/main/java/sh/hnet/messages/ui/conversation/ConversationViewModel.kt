package sh.hnet.messages.ui.conversation

import android.app.Application
import android.util.Log
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.Draft
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Box
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.ConversationLayout
import sh.hnet.messages.model.Counter
import sh.hnet.messages.model.SendOutcome
import sh.hnet.messages.model.SmsCounting
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.sms.SmsSender

/**
 * One conversation as the screen shows it.
 *
 * @param addresses The other participants
 * @param people Their contacts by address
 * @param items Day separators and bubbles, oldest first
 * @param more Older messages exist beyond [items]
 * @param messageCount Messages read (before those being deleted are left out), for paging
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

    /** The composer shows for one participant who can be answered (SPEC §5.3.8); a group's MMS composer comes with MMS. */
    val canWrite: Boolean get() = addresses.size == 1 && Addresses.canReply(addresses.single())
}

/**
 * The composer's state (SPEC §4.2, SPEC-part-counter): the part counter (with its setting on) and whether Send can go.
 */
data class ComposerState(val counter: Counter? = null, val canSend: Boolean = false)

/**
 * A conversation (SPEC §5.3, §5.4): its messages, the newest [PAGE] first, 50 more each time the screen nears the oldest one shown, read again after every change of the messages or the contacts; and its composer – the field, its draft kept in the app's database (LOGIKA D7) when the screen is left, the counter, sending. While the screen is resumed its received messages are marked read and its notifications go.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ConversationViewModel(application: Application, threadId: Long) : AndroidViewModel(application) {
    private val app = application as MessagesApplication

    /** The conversation's thread: the one opened, until the provider removes it (all its messages deleted) and a message sent makes a new one. */
    private val thread = MutableStateFlow(threadId)

    /** The participants as last known: from the provider, else the draft's (a draft-only thread the provider removed). */
    @Volatile
    private var known: List<String> = emptyList()

    private val limit = MutableStateFlow(PAGE)
    private val visible = MutableStateFlow(false)
    private var last = ConversationState()

    /** The composer's text; its draft is put in once read. */
    val field = TextFieldState()

    init {
        viewModelScope.launch {
            val draft = withContext(Dispatchers.IO) { runCatching { app.drafts.get(threadId) }.getOrNull() }
            if (draft != null) {
                if (known.isEmpty()) known = draft.recipients
                // Typed meanwhile: what was typed wins
                if (field.text.isEmpty()) field.setTextAndPlaceCursorAtEnd(draft.text)
            }
            // A link's text: into the field, after what is there (a draft isn't overwritten)
            app.pendingBodies.collect { bodies ->
                val body = bodies[thread.value] ?: return@collect
                app.pendingBodies.update { it - thread.value }
                val text = field.text.toString()
                if (!text.contains(body)) field.setTextAndPlaceCursorAtEnd(if (text.isBlank()) body else text.trimEnd() + "\n" + body)
            }
        }
    }

    val state: StateFlow<ConversationState> = merge(app.store.changes, app.people.changes).debounce(200).onStart { emit(Unit) }
        .combine(limit) { _, limit -> limit }
        .combine(app.preferences.display) { limit, _ -> limit }
        .combine(thread) { limit, thread -> limit to thread }
        .combine(app.deletes.hidden) { (limit, thread), hidden -> Triple(limit, thread, hidden) }
        .mapLatest { (limit, thread, hidden) -> read(thread, limit, hidden) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConversationState())

    val composer: StateFlow<ComposerState> = snapshotFlow { field.text.toString() }
        .combine(app.preferences.sending) { text, settings ->
            val outgoing = SmsCounting.outgoing(text, settings.withoutPolish, emergency = false)
            ComposerState(
                counter = if (text.isEmpty() || !settings.partCounter) null else SmsCounting.counter(text, SmsSender.length(outgoing), settings.withoutPolish),
                canSend = text.isNotBlank(),
            )
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ComposerState())

    private fun read(threadId: Long, limit: Int, hidden: Set<String>): ConversationState = try {
        // A thread the provider removed (its messages deleted) keeps its participants here, so the screen and the composer stay
        val addresses = app.store.participants(threadId).ifEmpty { known }.also { known = it }
        val people = addresses.mapNotNull { address -> app.people.of(address)?.let { address to it } }.toMap()
        val page = app.store.messages(threadId, limit, addresses.size > 1)
        if (visible.value && page.messages.any { it.box == Box.INBOX && !it.read }) markRead()
        val shown = if (hidden.isEmpty()) page.messages else page.messages.filter { it.key !in hidden }
        ConversationState(true, addresses, people, ConversationLayout.items(shown, ZoneId.systemDefault(), addresses.size > 1), page.more, page.messages.size).also { last = it }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The role taken away, or a provider that fails to answer: what was read last stays; the log names the failure (no content)
        Log.w(TAG, "Couldn't read the conversation", e)
        last.copy(loaded = true)
    }

    /** Select all: every message of the conversation, not only the pages read so far. */
    fun loadAll() {
        if (state.value.more) limit.value = Int.MAX_VALUE
    }

    /** The screen nears the oldest message shown: 50 more, when there are more. */
    fun loadMore() {
        // Once per page: only when the page asked for last has arrived (the separators don't count)
        if (state.value.more && state.value.messageCount >= limit.value) limit.value += PAGE
    }

    /** Sends what the field holds (SPEC §5.4): the field empties and its draft goes at once; the message shows as "Sending…" when the provider has it. */
    fun send() {
        val text = field.text.toString()
        val address = state.value.addresses.singleOrNull() ?: return
        if (text.isBlank() || !Addresses.canReply(address)) return
        field.clearText()
        val before = thread.value
        // In the app's scope: leaving the screen right after Send doesn't stop the message
        app.appScope.launch(Dispatchers.IO) {
            runCatching { app.drafts.delete(before) }
            // A new thread when the old one went: the screen follows the message there
            val sent = app.sender.send(address, text)
            if (sent != null && sent != thread.value) {
                thread.value = sent
                if (visible.value) app.visibleThread.value = sent
            }
        }
    }

    /** Messages the user sent again here, until their try ends. */
    private val retried = MutableStateFlow(emptySet<Long>())

    private val noService = MutableStateFlow(emptySet<Long>())

    /** SMS the user sent again here that found no service again: their bubble says so in the error color for a moment, then shows its state again. A failure shows as the failed state itself. */
    val stillNoService: StateFlow<Set<Long>> = noService

    init {
        viewModelScope.launch {
            app.sendResults.filter { (id, _) -> id in retried.value }.collect { (id, outcome) ->
                retried.update { it - id }
                if (outcome is SendOutcome.Queued) {
                    noService.update { it + id }
                    launch {
                        delay(NOTICE_MS)
                        noService.update { it - id }
                    }
                }
            }
        }
    }

    /** A failed or waiting message sent again (SPEC §5.3.4), at once: a waiting one doesn't wait for its next try. */
    fun retry(id: Long) {
        retried.update { it + id }
        app.appScope.launch(Dispatchers.IO) {
            MessageNotifications.cancelNotSent(app, thread.value)
            runCatching { app.sender.retry(id) }
        }
    }

    /** What the app's database keeps about a message (why it wasn't sent), for its details. */
    suspend fun meta(key: String): MessageMeta? = withContext(Dispatchers.IO) { runCatching { app.meta.get(key) }.getOrNull() }


    /** The screen resumed ([on]) or left: while resumed, new messages are read at once and notify nothing (SPEC §5.12); leaving keeps the draft. */
    fun setVisible(on: Boolean) {
        if (!on) {
            release()
            saveDraft()
        }
        visible.value = on
        if (on) {
            app.visibleThread.value = thread.value
            markRead()
            MessageNotifications.cancelNotSent(app, thread.value)
        }
    }

    /** The field's text as the conversation's draft, or no draft when it is empty (SPEC §5.4.2). In the app's scope: the screen may be going. */
    private fun saveDraft() {
        val text = field.text.toString()
        val threadId = thread.value
        val recipients = known
        app.appScope.launch(Dispatchers.IO) {
            runCatching {
                if (text.isBlank()) app.drafts.delete(threadId) else app.drafts.put(Draft.of(threadId, text, recipients))
            }
        }
    }

    /** Only the screen that said it is visible takes it back: Details shares the thread but never shows its messages. */
    private fun release() {
        if (visible.value && app.visibleThread.value == thread.value) app.visibleThread.value = null
    }

    private fun markRead() {
        val threadId = thread.value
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

        /** How long "Still no service" stays on a bubble. */
        private const val NOTICE_MS = 3_000L
    }
}
