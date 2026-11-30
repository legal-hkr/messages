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
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.ConversationSim
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.data.Draft
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.mms.MmsDownloads
import sh.hnet.messages.mms.MmsState
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Box
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.ConversationLayout
import sh.hnet.messages.model.Counter
import sh.hnet.messages.model.MediaPage
import sh.hnet.messages.model.RememberedSim
import sh.hnet.messages.model.SendOutcome
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.SimChoice
import sh.hnet.messages.model.SimPick
import sh.hnet.messages.model.SmsCounting
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.PhoneProblem
import sh.hnet.messages.phone.PhoneProblems
import sh.hnet.messages.phone.PhoneStateWatcher
import sh.hnet.messages.phone.Sims
import sh.hnet.messages.sms.SmsSender

/**
 * One conversation as the screen shows it.
 *
 * @param addresses The other participants
 * @param people Their contacts by address
 * @param items Day separators and bubbles, oldest first
 * @param more Older messages exist beyond [items]
 * @param messageCount Messages read (before those being deleted are left out), for paging
 * @param simNames The SIM separators' names by subscription id (the phone's SIMs, else as last seen)
 */
data class ConversationState(
    val loaded: Boolean = false,
    val addresses: List<String> = emptyList(),
    val people: Map<String, Person> = emptyMap(),
    val items: List<ConversationItem> = emptyList(),
    val more: Boolean = false,
    val messageCount: Int = 0,
    val simNames: Map<Int, String> = emptyMap(),
) {
    val group: Boolean get() = addresses.size > 1

    /** The composer shows for one participant who can be answered (SPEC §5.3.8); a group's MMS composer comes with MMS. */
    val canWrite: Boolean get() = addresses.size == 1 && Addresses.canReply(addresses.single())
}

/**
 * The composer's state (SPEC §4.2, SPEC-part-counter): the part counter (with its setting on) and whether Send can go.
 */
/**
 * The conversation's SIM (SPEC §5.4.5, §5.18).
 *
 * @param sims The phone's SIMs in slot order; the line above the field shows with two or more
 * @param current The one it sends with; null with two SIMs and none known (Send asks)
 * @param gone The remembered SIM's name when it is gone, for the card telling it once
 * @param problem What keeps the phone from sending (no SIM, a locked SIM; airplane and no service only queue)
 * @param asking Send opened the SIM menu
 * @param known The conversation's remembered SIM has been read (until then Send doesn't ask: the sender reads it itself)
 * @param off The conversation's remembered SIM while it is off or gone: listed in the SIM menu, disabled (SPEC-sim-and-composer §4)
 */
data class SimState(
    val sims: List<Sim> = emptyList(),
    val current: Sim? = null,
    val gone: String? = null,
    val problem: PhoneProblem? = null,
    val asking: Boolean = false,
    val known: Boolean = false,
    val off: Sim? = null,
) {
    /** The SIM is named (the top bar, Details): two SIMs, or the conversation's switched off while one is left (its menu then shows it disabled); only once the remembered SIM is read, so "Choose SIM" doesn't flash. */
    val shown: Boolean get() = known && (sims.size >= 2 || off != null)

    /** No SIM to send with: Send is off, with the reason (SPEC §5.18). */
    val blocked: Boolean get() = problem == PhoneProblem.NO_SIM || problem == PhoneProblem.SIM_LOCKED
}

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
        // A second SIM put in or taken out: the SIM separators come or go
        .combine(app.simList) { asked, sims -> asked to sims }
        .mapLatest { (asked, sims) ->
            val (limit, thread, hidden) = asked
            read(thread, limit, hidden, sims)
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ConversationState())

    /**
     * The conversation's pictures and videos for the viewer (SPEC §5.7), oldest first, read again after every change of the messages; deleted ones (Undo still waiting) left out. Read only while the viewer is open; null until first read, and the last read kept when a read fails (an empty list would close the viewer).
     */
    /** Group MMS senders by message, kept across the media's reads (only ever touched by one read at a time: `mapLatest` on one flow). */
    private val mediaSenders = Collections.synchronizedMap(HashMap<Long, String?>())

    val media: StateFlow<List<MediaPage>?> = app.store.changes.debounce(200).onStart { emit(Unit) }
        .combine(thread) { _, thread -> thread }
        .combine(app.deletes.hidden) { thread, hidden -> thread to hidden }
        .mapLatest { (thread, hidden) ->
            try {
                app.store.media(thread, app.store.participants(thread).ifEmpty { known }.size > 1, mediaSenders).filter { it.messageKey !in hidden }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read the conversation's media", e)
                null
            }
        }
        .filterNotNull()
        .flowOn(Dispatchers.IO)
        // Forgotten once the viewer has gone: a later opening must not start from an old list (review: wrong first page, or closed at once)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), null)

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

    /** The SIM menu opened by Send itself (two SIMs, none known for the conversation: asked once, SPEC §5.4.5). */
    private val askingSim = MutableStateFlow(false)

    /** The conversation's remembered SIM row, by its addresses; [ROW_UNREAD] until they are known (Send then leaves the choice to the sender, which reads the row itself). */
    private val simRow = state.map { it.addresses }.distinctUntilChanged().flatMapLatest { addresses ->
        if (addresses.isEmpty()) flowOf(ROW_UNREAD) else app.database.sims().observe(Conversations.key(addresses)).map { RowRead(it) }.catch { emit(RowRead(null)) }
    }

    /** The conversation's SIM line, the phone's problem for sending, and whether Send waits for a SIM to be chosen; worked out again with every change of the conversation too (a message received on the other SIM). */
    val sim: StateFlow<SimState> = combine(
        app.simList,
        simRow,
        app.preferences.sending.map { it.defaultSim }.distinctUntilChanged(),
        // Its first word may be a while coming (it waits for the network): no problem meanwhile, so the SIM line doesn't wait for it
        PhoneStateWatcher(app).signals().map { signals -> signals?.let(PhoneProblems::of) }.onStart { emit(null) },
        askingSim,
    ) { sims, row, defaultSim, problem, asking -> SimInputs(sims, row, defaultSim, problem, asking) }
        // Again with the newest message (a message received on the other SIM), not the count, which stays at the page's size
        .combine(state.map { it.items.lastOrNull()?.key }.distinctUntilChanged()) { inputs, _ -> inputs }
        .mapLatest { inputs -> simState(inputs) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SimState())

    private class RowRead(val row: ConversationSim?)

    private class SimInputs(val sims: List<Sim>, val row: RowRead, val defaultSim: RememberedSim?, val problem: PhoneProblem?, val asking: Boolean)

    private suspend fun simState(inputs: SimInputs): SimState {
        val row = inputs.row.row
        val sims = inputs.sims
        val remembered = row?.let { RememberedSim(it.subId, it.slot, it.name) }
        val last = runCatching { app.store.lastReceivedSubId(thread.value) }.getOrNull()
        val pick = SimChoice.pick(sims, remembered, last, inputs.defaultSim, Sims.systemDefault())
        val gone = SimChoice.gone(remembered, sims)
        // The remembered SIM back in the phone: its absence may be told again next time (only when it is really there, not while no SIM can be read)
        if (row != null && row.goneNoticed && SimChoice.resolve(remembered, sims) != null) {
            try {
                app.database.sims().setGoneNoticed(row.addresses, row.subId, false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Told again some other time
            }
        }
        // The menu Send opened has nothing to ask any more (a SIM taken out, one left): it doesn't come back by itself later
        if (inputs.asking && pick != SimPick.Ask) askingSim.value = false
        return SimState(
            sims = sims,
            // One SIM left: it is the one used ("This conversation now uses …")
            current = when (pick) {
                is SimPick.Use -> pick.sim
                is SimPick.Only -> sims.singleOrNull()
                SimPick.Ask -> null
            },
            gone = gone?.takeIf { row?.goneNoticed != true },
            problem = inputs.problem,
            asking = inputs.asking && pick == SimPick.Ask,
            known = inputs.row !== ROW_UNREAD,
            off = if (gone != null && remembered != null) Sim(remembered.subId, remembered.slot, remembered.name) else null,
        )
    }

    /** The user chose [chosen] for the conversation (the SIM menu): remembered; Send that asked for it then sends. */
    fun chooseSim(chosen: Sim) {
        val addresses = state.value.addresses
        val thenSend = askingSim.value
        askingSim.value = false
        app.appScope.launch(Dispatchers.IO) {
            if (addresses.isNotEmpty()) runCatching { app.sims.remember(addresses, chosen) }
        }
        if (thenSend) send(chosen.subId)
    }

    /** The SIM menu that Send opened was closed without a choice. */
    fun dismissSimAsk() {
        askingSim.value = false
    }

    private fun read(threadId: Long, limit: Int, hidden: Set<String>, sims: List<Sim>): ConversationState = try {
        // A thread the provider removed (its messages deleted) keeps its participants here, so the screen and the composer stay
        val addresses = app.store.participants(threadId).ifEmpty { known }.also { known = it }
        val people = addresses.mapNotNull { address -> app.people.of(address)?.let { address to it } }.toMap()
        val page = app.store.messages(threadId, limit, addresses.size > 1)
        if (visible.value && page.messages.any { it.box == Box.INBOX && !it.read }) markRead()
        val shown = if (hidden.isEmpty()) page.messages else page.messages.filter { it.key !in hidden }
        val twoSims = sims.size >= 2
        val items = ConversationLayout.items(shown, ZoneId.systemDefault(), addresses.size > 1, twoSims)
        val simNames = if (!twoSims) {
            emptyMap()
        } else {
            items.filterIsInstance<ConversationItem.SimChange>().map { it.subId }.distinct().mapNotNull { id ->
                (sims.firstOrNull { it.subId == id } ?: Sims.seen(app, id))?.let { id to it.name }
            }.toMap()
        }
        ConversationState(true, addresses, people, items, page.more, page.messages.size, simNames).also { last = it }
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

    /**
     * Sends what the field holds (SPEC §5.4) with the conversation's SIM ([chosen] when the menu Send opened gave it): the field empties and its draft goes at once; the message shows as "Sending…" when the provider has it. Two SIMs and none known for the conversation: the SIM menu opens instead, once.
     */
    fun send(chosen: Int? = null) {
        val text = field.text.toString()
        val address = state.value.addresses.singleOrNull() ?: return
        if (text.isBlank() || !Addresses.canReply(address)) return
        val simNow = sim.value
        // An emergency number never waits for a SIM to be chosen: the sender's choice without asking
        if (chosen == null && simNow.known && simNow.sims.size >= 2 && simNow.current == null && !app.sender.isEmergency(address)) {
            askingSim.value = true
            return
        }
        // Before the remembered SIM is read the sender looks it up itself
        val subId = chosen ?: simNow.current?.subId?.takeIf { simNow.known }
        field.clearText()
        val before = thread.value
        // In the app's scope: leaving the screen right after Send doesn't stop the message
        app.appScope.launch(Dispatchers.IO) {
            runCatching { app.drafts.delete(before) }
            // A new thread when the old one went: the screen follows the message there
            val sent = app.sender.send(address, text, subId)
            if (sent != null && sent != thread.value) {
                thread.value = sent
                if (visible.value) app.visibleThread.value = sent
            }
        }
    }

    /** Where each MMS not downloaded yet stands (downloading, waiting for data, failed, expired), by its row: the bubbles' states (SPEC §4.7). */
    val mmsStates: StateFlow<Map<Long, MmsState>> = app.meta.observeMms()
        .map { rows -> rows.mapNotNull { row -> row.key.removePrefix(MmsDownloads.KEY_PREFIX).toLongOrNull()?.let { id -> MmsState.entries.firstOrNull { it.name == row.failure }?.let { id to it } } }.toMap() }
        .catch { emit(emptyMap()) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Download, or Retry, on an MMS not downloaded yet (SPEC §4.7): the user's, so the carrier gets an m-acknowledge-ind. In the app's scope: leaving the screen doesn't stop it. */
    fun downloadMms(id: Long) {
        app.appScope.launch(Dispatchers.IO) { runCatching { app.mms.download(id, auto = false) } }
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
            noticeGoneSim()
            askingSim.value = false
        }
        visible.value = on
        if (on) {
            app.visibleThread.value = thread.value
            markRead()
            MessageNotifications.cancelNotSent(app, thread.value)
        }
    }

    /** The card "(Play) is gone" was seen: told once (SPEC §5.18), until the SIM comes back and goes again. */
    private fun noticeGoneSim() {
        val gone = sim.value.gone ?: return
        val addresses = state.value.addresses
        app.appScope.launch(Dispatchers.IO) {
            // Only the gone SIM's row: a SIM chosen meanwhile isn't overwritten
            runCatching { app.database.sims().setGoneNoticedByName(Conversations.key(addresses), gone, true) }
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
        /** The SIM row before the conversation's addresses are known. */
        private val ROW_UNREAD = RowRead(null)

        private const val TAG = "Conversation"
        const val PAGE = 50

        /** How long "Still no service" stays on a bubble. */
        private const val NOTICE_MS = 3_000L
    }
}
