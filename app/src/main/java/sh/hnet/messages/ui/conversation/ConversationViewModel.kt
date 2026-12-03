package sh.hnet.messages.ui.conversation

import sh.hnet.messages.sched.ScheduledMessages
import sh.hnet.messages.data.Scheduled
import sh.hnet.messages.model.Reactions
import sh.hnet.messages.model.Reaction
import androidx.core.net.toUri
import sh.hnet.messages.share.SharedItem
import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.telephony.SubscriptionManager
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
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
import kotlinx.serialization.json.Json
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.MmsSettings
import sh.hnet.messages.SendingSettings
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.ConversationFlags
import sh.hnet.messages.data.ConversationSim
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.data.DeleteQueue
import sh.hnet.messages.data.Draft
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.mms.MmsDownloads
import sh.hnet.messages.mms.MmsSendState
import sh.hnet.messages.mms.MmsSender
import sh.hnet.messages.mms.MmsState
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.mms.VoiceRecorder
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Box
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.ConversationLayout
import sh.hnet.messages.model.Counter
import sh.hnet.messages.model.GroupSend
import sh.hnet.messages.model.MediaPage
import sh.hnet.messages.model.MmsLimits
import sh.hnet.messages.model.MmsPacking
import sh.hnet.messages.model.MuteFor
import sh.hnet.messages.model.OutgoingAttachment
import sh.hnet.messages.model.RememberedSim
import sh.hnet.messages.model.SendOutcome
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.SimChoice
import sh.hnet.messages.model.SimPick
import sh.hnet.messages.model.SmsCounting
import sh.hnet.messages.model.VoiceNotes
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.PhoneProblem
import sh.hnet.messages.phone.PhoneProblems
import sh.hnet.messages.phone.PhoneStateWatcher
import sh.hnet.messages.phone.Sims
import sh.hnet.messages.sms.SmsSender
import sh.hnet.messages.ui.list.FlagsUndo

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
    /** Reactions sent as text, on the messages they name (SPEC §5.3.5), by message key. */
    val reactions: Map<String, List<Reaction>> = emptyMap(),
    /** Every reaction message taken for a message (deleted with it), by its key. */
    val consumed: Map<String, List<String>> = emptyMap(),
    /** A reaction message's key to the message it names (a search result opening it goes there). */
    val reactionTargets: Map<String, String> = emptyMap(),
) {
    val group: Boolean get() = addresses.size > 1

    /** The composer shows when everyone in the conversation can be answered (SPEC §5.3.8: not a sender name); a group too (SPEC §5.6). */
    val canWrite: Boolean get() = addresses.isNotEmpty() && addresses.all { Addresses.canReply(it) }

    /** Something was written here already: a group with messages is answered as a group ([GroupSend]). */
    val hasMessages: Boolean get() = items.any { it is ConversationItem.Bubble }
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

/**
 * What the composer shows and Send does.
 *
 * @param mms The message goes as MMS (SPEC §5.4.4): an attachment, a subject, or a text over the carrier's threshold
 * @param mmsCount How many MMS it goes as: attachments that don't fit one are split (SPEC §5.4.6)
 * @param tooLarge An attachment too large for any MMS: the composer rings it, Send says so instead of sending
 * @param scaled Pictures were made smaller to fit
 */
data class ComposerState(
    val counter: Counter? = null,
    val canSend: Boolean = false,
    val mms: Boolean = false,
    val mmsCount: Int = 1,
    val tooLarge: OutgoingAttachment? = null,
    val scaled: Boolean = false,
    val limits: MmsLimits = MmsLimits(),
    val send: GroupSend = GroupSend.ONE,
    val people: Int = 1,
)

/** What the composer says in a snackbar. */
enum class ComposerNote { UNREADABLE, TOO_LARGE, TOO_MANY, NOT_SAVED, TIME_PASSED }

/**
 * A conversation (SPEC §5.3, §5.4): its messages, the newest [PAGE] first, 50 more each time the screen nears the oldest one shown, read again after every change of the messages or the contacts; and its composer – the field, its draft kept in the app's database (LOGIKA D7) when the screen is left, the counter, sending. While the screen is resumed its received messages are marked read and its notifications go.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ConversationViewModel(application: Application, threadId: Long, private val delivery: Long = 0) : AndroidViewModel(application) {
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

    /** The MMS's subject (SPEC §5.4.7): its field shows by itself whenever the message is an MMS (owner, 1 Dec 2026), and a subject in it makes it one. */
    val subject = TextFieldState()

    /** The attachments of the message being written (SPEC §5.4.6), prepared; kept with the draft. */
    val attachments = MutableStateFlow<List<OutgoingAttachment>>(emptyList())

    /** The time chosen in Send's schedule menu (SPEC §5.13): Send then schedules the message for it; null sends now. */
    val scheduleAt = MutableStateFlow<Long?>(null)

    /** Attachments being prepared (a picture made smaller takes a moment). */
    private val preparing = MutableStateFlow(0)
    val adding: StateFlow<Int> = preparing

    /** The screen is gone: attachments still being prepared save the draft themselves when done. */
    @Volatile
    private var cleared = false

    /** The carrier's limits for the conversation's SIM. */
    private val limits = MutableStateFlow(MmsLimits())

    /** What the composer says once (an attachment that couldn't be read, Send with one too large). */
    val notes = MutableSharedFlow<ComposerNote>(extraBufferCapacity = 4)

    init {
        viewModelScope.launch {
            val draft = withContext(Dispatchers.IO) { runCatching { app.drafts.get(threadId) }.getOrNull() }
            draftStamp = draft?.updatedAt ?: 0L
            draftLoaded = true
            if (draft != null) {
                if (known.isEmpty()) known = draft.recipients
                // Typed meanwhile: what was typed wins
                if (field.text.isEmpty()) field.setTextAndPlaceCursorAtEnd(draft.text)
                draft.subject?.let { kept -> if (subject.text.isEmpty()) subject.setTextAndPlaceCursorAtEnd(kept) }
                val kept = runCatching { Json.decodeFromString<List<OutgoingAttachment>>(draft.attachments) }.getOrNull().orEmpty()
                if (kept.isNotEmpty()) attachments.update { kept + it }
            }
            // Only what was delivered to this opening (its token): another window's copy of the same conversation takes nothing (review)
            if (delivery == 0L) return@launch
            // The Scheduled page's Edit: that message back in the composer with its time
            launch {
                app.pendingEdits.collect { edits ->
                    val id = edits[delivery] ?: return@collect
                    app.pendingEdits.update { it - delivery }
                    editScheduled(id)
                }
            }
            // Shared or forwarded content (SPEC §5.16): the text into the field after what is there, the files as attachments in their order; never sent by itself
            launch {
                app.pendingShares.collect { shares ->
                    val shared = shares[delivery] ?: return@collect
                    app.pendingShares.update { it - delivery }
                    shared.text?.takeIf { it.isNotBlank() }?.let { body ->
                        val text = field.text.toString()
                        if (!text.contains(body)) field.setTextAndPlaceCursorAtEnd(if (text.isBlank()) body else text.trimEnd() + "\n" + body)
                    }
                    attachShared(shared.items)
                }
            }
            // A link's text: into the field, after what is there (a draft isn't overwritten)
            app.pendingBodies.collect { bodies ->
                val body = bodies[delivery] ?: return@collect
                app.pendingBodies.update { it - delivery }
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

    /** How a message here goes (SPEC §5.6): to one person, one group MMS, or each their own. */
    private val groupSend: StateFlow<GroupSend> = combine(state, app.preferences.sending.map { it.separateSms }.distinctUntilChanged(), limits) { state, separate, limits ->
        GroupSend.of(state.addresses.size, state.hasMessages, separate, limits.groupMms)
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GroupSend.ONE)

    /** How a message goes right now, read fresh (Send can't wait for [groupSend], which follows the screen only while it's watched – review). */
    private fun groupSendNow(): GroupSend = GroupSend.of(state.value.addresses.size, state.value.hasMessages, sendingSettings.value.separateSms, limits.value.groupMms)

    /** Settings › Sending as last read. */
    private val sendingSettings = app.preferences.sending.stateIn(viewModelScope, SharingStarted.Eagerly, SendingSettings())

    val composer: StateFlow<ComposerState> = combine(
        snapshotFlow { field.text.toString() },
        snapshotFlow { subject.text.toString() },
        app.preferences.sending,
        attachments,
        limits,
    ) { text, subjectText, settings, attached, limits -> ComposerInputs(text, subjectText, settings, attached, limits) }.combine(groupSend) { inputs, send ->
        val (text, subjectText, settings, attached, limits) = inputs
        val outgoing = SmsCounting.outgoing(text, settings.withoutPolish, emergency = false)
        val length = SmsSender.length(outgoing)
        // A group MMS is an MMS whatever it holds; separate messages are each as their content makes them
        val mms = isMms(text, subjectText, attached, limits) || send == GroupSend.GROUP_MMS
        ComposerState(
            counter = when {
                !settings.partCounter -> null
                // An MMS's ring: how full its last MMS is (owner, 1 Dec 2026), its number on the MMS badge
                mms -> MmsPacking.counter(sendable(attached).map { it.size }, firstBytes(text, subjectText), limits.budget)
                text.isEmpty() -> null
                else -> SmsCounting.counter(text, length, settings.withoutPolish)
            },
            canSend = text.isNotBlank() || attached.isNotEmpty() || mmsSubject(subjectText) != null,
            mms = mms,
            mmsCount = if (mms) packs(text, subjectText, sendable(attached), limits).size else 1,
            tooLarge = attached.firstOrNull { it.tooLarge },
            scaled = attached.any { it.scaled },
            limits = limits,
            send = send,
            people = state.value.addresses.size,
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
    init {
        // The carrier's limits follow the conversation's SIM (the default one's until it is known)
        viewModelScope.launch {
            sim.map { it.current?.subId }.distinctUntilChanged().collectLatest { subId ->
                limits.value = withContext(Dispatchers.IO) { OutgoingFiles.limits(app, Sims.real(subId ?: SubscriptionManager.getDefaultSmsSubscriptionId())) }
            }
        }
    }


    /** Where each MMS being sent stands (sending, waiting for data, trying again), by its row: the bubbles' state lines. */
    val mmsSendStates: StateFlow<Map<Long, MmsSendState>> = app.meta.observeSends()
        .map { rows -> rows.mapNotNull { row -> row.key.removePrefix(MmsSender.KEY_PREFIX).toLongOrNull()?.let { id -> MmsSendState.entries.firstOrNull { it.name == row.failure }?.let { id to it } } }.toMap() }
        .catch { emit(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** A failed MMS sent again (a tap on its bubble). */
    /**
     * An MMS sent again by hand: a failed one into the outbox again; one waiting for mobile data or another try at once (owner, 1 Dec 2026: as a waiting SMS). Always tried, mobile data off or not (the SIM's "MMS without mobile data" setting may let it go): when the system answers no data again, its bubble says so for a moment, as an SMS that finds no service.
     */
    fun retryMms(id: Long) {
        val waiting = mmsSendStates.value.containsKey(id)
        if (waiting) mmsRetried.update { it + id }
        app.appScope.launch(Dispatchers.IO) {
            if (!waiting) app.mmsSender.retry(id)
            // Not sent now (the job's try under way, gone meanwhile): no try of the user's to follow
            else if (!app.mmsSender.sendNow(id)) mmsRetried.update { it - id }
        }
    }

    /** MMS the user sent again here, until their try ends. */
    private val mmsRetried = MutableStateFlow(emptySet<Long>())

    private val noData = MutableStateFlow(emptySet<Long>())

    /** MMS the user sent again here that waits again – for mobile data, or for the carrier's server: their bubble says so in the error color for a moment, as [stillNoService]. */
    val stillMmsWaiting: StateFlow<Set<Long>> = noData

    private fun noticeStillWaiting(id: Long) {
        noData.update { it + id }
        viewModelScope.launch {
            delay(NOTICE_MS)
            noData.update { it - id }
        }
    }

    init {
        viewModelScope.launch {
            // The end of a try the user started, whatever it was (review: a later automatic try's "no data" was said as if tapped)
            app.mmsSender.ends.filter { (id, _) -> id in mmsRetried.value }.collect { (id, state) ->
                mmsRetried.update { it - id }
                if (state == MmsSendState.WAITING_FOR_DATA || state == MmsSendState.RETRYING) noticeStillWaiting(id)
            }
        }
    }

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
        val kept = if (hidden.isEmpty()) page.messages else page.messages.filter { it.key !in hidden }
        // Reactions sent as text go onto the messages they name, not into the list (SPEC §5.3.5)
        val applied = Reactions.apply(kept, addresses.singleOrNull())
        val shown = applied.messages
        val twoSims = sims.size >= 2
        val items = ConversationLayout.items(shown, ZoneId.systemDefault(), addresses.size > 1, twoSims)
        val simNames = if (!twoSims) {
            emptyMap()
        } else {
            items.filterIsInstance<ConversationItem.SimChange>().map { it.subId }.distinct().mapNotNull { id ->
                (sims.firstOrNull { it.subId == id } ?: Sims.seen(app, id))?.let { id to it.name }
            }.toMap()
        }
        ConversationState(true, addresses, people, items, page.more, page.messages.size, simNames, applied.reactions, applied.consumed, applied.targets).also { last = it }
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
        // A time chosen: Send schedules (SPEC §5.13); the SIM, if none is known, is the sender's choice at the time
        if (scheduleAt.value != null) {
            schedule(chosen)
            return
        }
        val text = field.text.toString()
        // Several people (SPEC §5.6): one group MMS, or each their own message
        when (groupSendNow()) {
            GroupSend.GROUP_MMS -> {
                sendMms(chosen)
                return
            }
            GroupSend.SEPARATE -> {
                sendSeparately(chosen)
                return
            }
            GroupSend.ONE -> Unit
        }
        val address = state.value.addresses.singleOrNull() ?: return
        // From what the composer holds now, not its last computed state, which may lag a moment behind (review)
        if (isMms(text, subject.text.toString(), attachments.value, limits.value)) {
            sendMms(chosen)
            return
        }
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
            if (sent == null) {
                // Not written (the provider refused it: storage full, the role gone): back into the composer and the draft, never lost (review)
                notes.tryEmit(ComposerNote.NOT_SAVED)
                withContext(Dispatchers.Main) { giveBack(text, null, emptyList(), null) }
                return@launch
            }
            if (sent != thread.value) {
                thread.value = sent
                withContext(Dispatchers.Main) { if (visible.value) claim(sent) }
            }
        }
    }

    /**
     * What couldn't be sent or scheduled back in the composer – merged with anything typed meanwhile, never over it – and kept at once as the draft (the screen may be gone, or the process may end). [at]: the scheduled time, back on its chip while it is still to come. Main thread.
     */
    private fun giveBack(text: String, subjectText: String?, attached: List<OutgoingAttachment>, at: Long?) {
        if (text.isNotBlank()) {
            val now = field.text.toString()
            field.setTextAndPlaceCursorAtEnd(if (now.isBlank()) text else text.trimEnd() + "\n" + now)
        }
        subjectText?.let { if (subject.text.isEmpty()) subject.setTextAndPlaceCursorAtEnd(it) }
        if (attached.isNotEmpty()) attachments.update { attached + it }
        if (at != null && at > System.currentTimeMillis() && scheduleAt.value == null) scheduleAt.value = at
        saveDraft()
    }

    /**
     * Sends what the composer holds as MMS (SPEC §5.4.4, §5.4.6): split into as many as the attachments need, the text and the subject with the first; asked for a SIM as an SMS is. An attachment too large for any MMS stops it, said in a snackbar.
     */
    private fun sendMms(chosen: Int?) {
        val attachedNow = attachments.value
        if (attachedNow.any { it.tooLarge }) {
            notes.tryEmit(ComposerNote.TOO_LARGE)
            return
        }
        val everyone = state.value.addresses
        if (everyone.isEmpty() || !everyone.all { Addresses.canReply(it) } || preparing.value > 0) return
        if (field.text.isBlank() && attachedNow.isEmpty() && subject.text.isBlank()) return
        val simNow = sim.value
        if (chosen == null && simNow.known && simNow.sims.size >= 2 && simNow.current == null && everyone.none { app.sender.isEmergency(it) }) {
            askingSim.value = true
            return
        }
        val subId = chosen ?: simNow.current?.subId?.takeIf { simNow.known }
        val rawText = field.text.toString()
        val rawSubject = subject.text.toString()
        val text = mmsText(rawText)
        val subjectText = mmsSubject(rawSubject)
        val attached = attachedNow
        val packs = packs(rawText, rawSubject, attached, limits.value)
        field.clearText()
        subject.clearText()
        attachments.value = emptyList()
        val before = thread.value
        val addresses = state.value.addresses
        // Its files kept from the start's tidy while they are sent: the draft that named them goes first (review)
        val held = OutgoingFiles.hold(attached)
        app.appScope.launch(Dispatchers.IO) {
            runCatching { app.drafts.delete(before) }
            // The thread asked for right before writing, as for an SMS: a conversation whose messages were all deleted lost its thread
            val threadId = runCatching { app.store.threadFor(addresses.toSet()) }.getOrNull()
            // Not to oneself: the own number may be among a group's people
            val to = runCatching { Sims.withoutOwn(app, addresses) }.getOrDefault(addresses)
            // What the provider refused goes back into the composer (or its draft), with its files: nothing is lost (review)
            var keptText = ""
            var keptSubject: String? = null
            val kept = ArrayList<OutgoingAttachment>()
            packs.forEachIndexed { index, pack ->
                val first = index == 0
                val items = pack.map { attached[it] }
                val sent = threadId != null && app.mmsSender.send(threadId, to, if (first) text else "", if (first) subjectText else null, items, subId) != null
                if (sent) {
                    items.forEach { OutgoingFiles.remove(app, it) }
                } else {
                    if (first) {
                        keptText = rawText
                        keptSubject = subjectText
                    }
                    kept += items
                }
            }
            // The conversation follows a new thread first, so a draft of what came back is saved where it now is
            if (threadId != null && threadId != thread.value) {
                thread.value = threadId
                if (visible.value) claim(threadId)
            }
            if (keptText.isNotEmpty() || keptSubject != null || kept.isNotEmpty()) {
                notes.tryEmit(ComposerNote.NOT_SAVED)
                withContext(Dispatchers.Main) {
                    // Merged with anything typed meanwhile, never over it (review)
                    if (keptText.isNotBlank()) {
                        val now = field.text.toString()
                        field.setTextAndPlaceCursorAtEnd(if (now.isBlank()) keptText else keptText.trimEnd() + "\n" + now)
                    }
                    keptSubject?.let { if (subject.text.isEmpty()) subject.setTextAndPlaceCursorAtEnd(it) }
                    attachments.update { kept + it }
                    // Kept at once as the draft: the screen may already be gone, or the process may end
                    saveDraft()
                }
            }
        }.invokeOnCompletion { OutgoingFiles.release(held) }
    }

    /** Separate messages written (SPEC §5.6): to how many, and for how many they couldn't be (theirs wait as drafts); the screen goes back to the list, saying so. */
    data class SeparateResult(val sent: Int, val failed: Int)

    /** The conversation's pins, archive and mute (SPEC §5.10), by its address set; null while nothing is set. */
    val flags: StateFlow<ConversationFlags?> = state.map { it.addresses }.distinctUntilChanged()
        .flatMapLatest { addresses -> if (addresses.isEmpty()) flowOf(null) else app.database.flags().observe(Conversations.key(addresses)).catch { emit(null) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Archived now: as of its newest message (one after it brought it back – review: the menu said Unarchive then). */
    val archived: StateFlow<Boolean> = combine(flags, state) { flags, state -> flags?.archived(newest(state)) == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private fun newest(state: ConversationState): Long = state.items.filterIsInstance<ConversationItem.Bubble>().maxOfOrNull { it.message.date } ?: 0L

    /** Archived now (as of its newest message), or back from Archive; returns its Undo, which puts the flags back as they were (a pin too). In the app's scope: the screen leaves right after. */
    fun archive(on: Boolean): () -> Unit {
        val addresses = state.value.addresses.takeIf { it.isNotEmpty() } ?: return {}
        val latest = newest(state.value).takeIf { it > 0 } ?: System.currentTimeMillis()
        return FlagsUndo.change(app, listOf(Conversations.key(addresses))) { _, flags -> if (on) flags.copy(archivedAt = latest, pinned = false) else flags.copy(archivedAt = null) }
    }

    /** This conversation's scheduled messages (SPEC §5.13), soonest first: their bubbles after its newest message. */
    val scheduled: StateFlow<List<Scheduled>> = state.map { Conversations.key(it.addresses) }.distinctUntilChanged()
        // By the conversation's people, not its thread id, which the provider may change (review)
        .flatMapLatest { key -> if (key.isEmpty()) flowOf(emptyList()) else app.database.scheduled().observeAll().map { all -> all.filter { ScheduledMessages.key(it) == key } } }
        .catch { emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Whether Send offers its schedule menu: never to an emergency number (SPEC rule 8), only where the message can go; worked out off the main thread (asking whether a number is an emergency one is a call to the phone's process; review). */
    val canSchedule: StateFlow<Boolean> = state.map { it.addresses }.distinctUntilChanged()
        .map { people -> people.isNotEmpty() && people.all { Addresses.canReply(it) } && people.none { app.sender.isEmergency(it) } }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * Send with a time chosen (SPEC §5.13): what the composer holds becomes a scheduled message – its text, subject and attachments (their files stay for it), how it goes (one person, a group MMS, each their own) and the SIM chosen –, the composer empties, and its alarm is set. A time gone meanwhile says so and nothing is scheduled.
     */
    fun schedule(chosen: Int? = null) {
        val at = scheduleAt.value ?: return
        if (at <= System.currentTimeMillis()) {
            notes.tryEmit(ComposerNote.TIME_PASSED)
            return
        }
        val attachedNow = attachments.value
        if (attachedNow.any { it.tooLarge }) {
            notes.tryEmit(ComposerNote.TOO_LARGE)
            return
        }
        val people = state.value.addresses
        val text = field.text.toString()
        val subjectText = subject.text.toString().takeIf { it.isNotBlank() }
        if (!canSchedule.value || preparing.value > 0 || (text.isBlank() && subjectText == null && attachedNow.isEmpty())) return
        val simNow = sim.value
        // Two SIMs and none known: asked as Send asks (review); the choice comes back through chooseSim
        if (chosen == null && simNow.known && simNow.sims.size >= 2 && simNow.current == null) {
            askingSim.value = true
            return
        }
        val entry = Scheduled(
            threadId = thread.value,
            addresses = people.joinToString("\n"),
            mode = groupSendNow().name,
            text = text,
            subject = subjectText,
            attachments = if (attachedNow.isEmpty()) "" else Json.encodeToString(attachedNow),
            at = at,
            subId = chosen ?: simNow.current?.subId?.takeIf { simNow.known },
        )
        field.clearText()
        subject.clearText()
        attachments.value = emptyList()
        scheduleAt.value = null
        val before = thread.value
        app.appScope.launch(Dispatchers.IO) {
            runCatching { app.drafts.delete(before) }
            draftStamp = 0L
            runCatching { app.scheduled.add(entry) }.onFailure {
                // Not kept: back into the composer with its time and saved as the draft from there (review: a draft written behind the cleared composer went with its next save)
                Log.e(TAG, "Couldn't schedule a message: ${it.javaClass.simpleName}")
                notes.tryEmit(ComposerNote.NOT_SAVED)
                withContext(Dispatchers.Main) { giveBack(entry.text, entry.subject, attachedNow, entry.at) }
            }
        }
    }

    /** Edit (SPEC §5.13): the scheduled message back in the composer with its time, after anything typed; it is no longer scheduled until Send again. */
    fun editScheduled(id: Long) {
        // In the app's scope: a screen closed right after Edit doesn't leave it taken off and nowhere (review)
        app.appScope.launch(Dispatchers.Main) {
            val entry = withContext(Dispatchers.IO) { runCatching { app.scheduled.remove(id) }.getOrNull() } ?: return@launch
            if (cleared) {
                // The screen went meanwhile: its conversation's draft takes it, after a draft there
                withContext(Dispatchers.IO) {
                    runCatching {
                        val draft = app.drafts.get(thread.value)
                        val text = listOfNotNull(draft?.text?.takeIf { it.isNotBlank() }, entry.text.takeIf { it.isNotBlank() }).joinToString("\n")
                        val before = draft?.attachments?.let { runCatching { Json.decodeFromString<List<OutgoingAttachment>>(it) }.getOrNull() }.orEmpty()
                        val kept = runCatching { Json.decodeFromString<List<OutgoingAttachment>>(entry.attachments) }.getOrNull().orEmpty()
                        val all = before + kept
                        app.drafts.put(Draft.of(thread.value, text, entry.recipients, draft?.subject ?: entry.subject, if (all.isEmpty()) "" else Json.encodeToString(all)))
                    }
                }
                return@launch
            }
            // Its people, whatever this screen's thread knows (a thread gone meanwhile has none; review)
            if (known.isEmpty()) known = entry.recipients
            val now = field.text.toString()
            field.setTextAndPlaceCursorAtEnd(if (now.isBlank()) entry.text else now.trimEnd() + "\n" + entry.text)
            entry.subject?.let { if (subject.text.isEmpty()) subject.setTextAndPlaceCursorAtEnd(it) }
            val kept = runCatching { Json.decodeFromString<List<OutgoingAttachment>>(entry.attachments) }.getOrNull().orEmpty()
            attachments.update { it + kept }
            scheduleAt.value = entry.at.takeIf { it > System.currentTimeMillis() }
            saveDraft()
        }
    }

    /** Send now (SPEC §5.13). */
    fun sendScheduledNow(id: Long) {
        app.appScope.launch(Dispatchers.IO) { runCatching { app.scheduled.send(id) } }
    }

    /** Cancel (SPEC §5.13): taken off at once; returns its Undo, which schedules it again. Its files stay for the Undo (the start's tidy takes them a day later). */
    suspend fun cancelScheduled(id: Long): (() -> Unit)? {
        val entry = withContext(Dispatchers.IO) { runCatching { app.scheduled.remove(id) }.getOrNull() } ?: return null
        return { app.appScope.launch(Dispatchers.IO) { runCatching { app.scheduled.restore(entry) } } }
    }

    /** Show as bubble (SPEC §5.12): the conversation's notification posted with its bubble opened, the notification itself hidden. */
    suspend fun showAsBubble() {
        val threadId = thread.value
        withContext(Dispatchers.IO) {
            runCatching {
                val colors = app.preferences.display.first().avatarColors
                MessageNotifications.showConversation(app, app.store, app.people, threadId, colors, alert = false, expandBubble = true)
            }.onFailure { Log.w(TAG, "Couldn't show the conversation as a bubble: ${it.javaClass.simpleName}") }
        }
    }

    /** "Not spam" (SPEC §5.11): out of the Blocked folder to the list, the rules never applying to it again. Returns its Undo. */
    fun notSpam(): () -> Unit {
        val addresses = state.value.addresses.takeIf { it.isNotEmpty() } ?: return {}
        return FlagsUndo.change(app, listOf(Conversations.key(addresses))) { _, flags -> flags.copy(caughtBy = null, caughtAt = null, notSpam = true) }
    }

    /** Muted for [time], or unmuted (null); a mute takes the conversation's notification away. */
    fun mute(time: MuteFor?) {
        val addresses = state.value.addresses.takeIf { it.isNotEmpty() } ?: return
        val until = time?.until(System.currentTimeMillis())
        val threadId = thread.value
        app.appScope.launch(Dispatchers.IO) {
            runCatching { app.database.flags().update(Conversations.key(addresses)) { it.copy(mutedUntil = until) } }
            if (until != null) MessageNotifications.cancelConversation(app, threadId)
        }
    }

    /** The conversation's thread now (it may have moved since the screen opened). */
    fun threadNow(): Long = thread.value

    /** The key a delete of this whole conversation goes by ([DeleteQueue.thread]). */
    fun deleteKey(): String = DeleteQueue.thread(thread.value)

    /** Each person's message gone (separate SMS, SPEC §5.6): the screen goes back to the list, saying to how many. */
    val sentSeparately = MutableSharedFlow<SeparateResult>(extraBufferCapacity = 1)

    /**
     * Separate messages (SPEC §5.6, owner, 1 Dec 2026): what the composer holds goes to each person on their own – an SMS, or MMS when it has attachments or a subject – into their one-to-one conversation, where their replies come too; this conversation has none of it, so the screen goes back to the list ([sentSeparately]). One that can't even be written is said as "not saved", the others go.
     */
    private fun sendSeparately(chosen: Int?) {
        val attachedNow = attachments.value
        if (attachedNow.any { it.tooLarge }) {
            notes.tryEmit(ComposerNote.TOO_LARGE)
            return
        }
        val everyone = state.value.addresses
        if (everyone.size < 2 || !everyone.all { Addresses.canReply(it) } || preparing.value > 0) return
        val rawText = field.text.toString()
        val rawSubject = subject.text.toString()
        if (rawText.isBlank() && attachedNow.isEmpty() && rawSubject.isBlank()) return
        val simNow = sim.value
        if (chosen == null && simNow.known && simNow.sims.size >= 2 && simNow.current == null && everyone.none { app.sender.isEmergency(it) }) {
            askingSim.value = true
            return
        }
        // The SIM asked for here, else each person's own (their conversation's, the default): the group's fallback would override what someone is always written with (review)
        val subId = chosen
        val mms = isMms(rawText, rawSubject, attachedNow, limits.value)
        val text = mmsText(rawText)
        val subjectText = mmsSubject(rawSubject)
        val packs = packs(rawText, rawSubject, attachedNow, limits.value)
        field.clearText()
        subject.clearText()
        attachments.value = emptyList()
        val before = thread.value
        val held = OutgoingFiles.hold(attachedNow)
        app.appScope.launch(Dispatchers.IO) {
            runCatching { app.drafts.delete(before) }
            val people = runCatching { Sims.withoutOwn(app, everyone) }.getOrDefault(everyone)
            val failed = ArrayList<String>()
            people.forEach { address ->
                val went = if (mms) {
                    val threadId = runCatching { app.store.threadFor(setOf(address)) }.getOrNull()
                    threadId != null && packs.withIndex().all { (index, pack) ->
                        val first = index == 0
                        runCatching { app.mmsSender.send(threadId, listOf(address), if (first) text else "", if (first) subjectText else null, pack.map { attachedNow[it] }, subId) }.getOrNull() != null
                    }
                } else {
                    runCatching { app.sender.send(address, rawText, subId) }.getOrNull() != null
                }
                if (!went) failed += address
            }
            if (failed.size == people.size) {
                // Nothing went: all of it back in the composer, kept as the draft, the screen stays (review: it said "Sent" and lost it)
                notes.tryEmit(ComposerNote.NOT_SAVED)
                withContext(Dispatchers.Main) {
                    if (rawText.isNotBlank() && field.text.isBlank()) field.setTextAndPlaceCursorAtEnd(rawText)
                    if (subjectText != null && subject.text.isEmpty()) subject.setTextAndPlaceCursorAtEnd(subjectText)
                    attachments.update { attachedNow + it }
                    saveDraft()
                }
                return@launch
            }
            // Someone's couldn't be written: what they should have got waits as the draft of their own conversation, with its files
            failed.forEach { address ->
                runCatching {
                    val threadId = app.store.threadFor(setOf(address))
                    app.drafts.put(Draft.of(threadId, rawText, listOf(address), subjectText, if (attachedNow.isEmpty()) "" else Json.encodeToString(attachedNow)))
                }
            }
            // Each MMS took its own copy of the files when it was written; drafts left for someone keep theirs
            if (failed.isEmpty()) attachedNow.forEach { OutgoingFiles.remove(app, it) }
            sentSeparately.tryEmit(SeparateResult(people.size - failed.size, failed.size))
        }.invokeOnCompletion { OutgoingFiles.release(held) }
    }

    /** Pictures, videos and files from the photo picker, the file picker, the camera or the keyboard, prepared for an MMS; at most [MmsPacking.MAX_ATTACHMENTS] in all. */
    fun attach(uris: List<Uri>, type: String? = null, then: () -> Unit = {}) {
        val room = MmsPacking.MAX_ATTACHMENTS - attachments.value.size - preparing.value
        val taken = uris.take(room.coerceAtLeast(0))
        // More than fit (the photo picker always allows 10): said, not dropped silently
        if (taken.size < uris.size) notes.tryEmit(ComposerNote.TOO_MANY)
        if (taken.isEmpty()) {
            then()
            return
        }
        val folder = thread.value
        val now = limits.value
        prepare(taken.size, then) {
            // Settings › MMS › Picture size, as it is when they are added
            val pictures = app.preferences.mms.first().pictureSize
            taken.mapNotNull { uri -> OutgoingFiles.add(app, folder, uri, now, pictures, type).also { if (it == null) notes.tryEmit(ComposerNote.UNREADABLE) } }
        }
    }

    /** Shared or forwarded files, prepared as [attach]'s, each with its own type and name, in their order; at most [MmsPacking.MAX_ATTACHMENTS] in all. */
    private fun attachShared(items: List<SharedItem>) {
        if (items.isEmpty()) return
        val room = MmsPacking.MAX_ATTACHMENTS - attachments.value.size - preparing.value
        val taken = items.take(room.coerceAtLeast(0))
        if (taken.size < items.size) notes.tryEmit(ComposerNote.TOO_MANY)
        if (taken.isEmpty()) return
        val folder = thread.value
        val now = limits.value
        prepare(taken.size) {
            val pictures = app.preferences.mms.first().pictureSize
            taken.mapNotNull { item -> OutgoingFiles.add(app, folder, item.uri.toUri(), now, pictures, item.type, item.name).also { if (it == null) notes.tryEmit(ComposerNote.UNREADABLE) } }
        }
    }

    /** A contact chosen in the contact picker, as its vCard. */
    fun attachContact(contact: Uri) {
        if (attachments.value.size + preparing.value >= MmsPacking.MAX_ATTACHMENTS) return
        val folder = thread.value
        val now = limits.value
        prepare(1) { listOfNotNull(OutgoingFiles.addContact(app, folder, contact, now).also { if (it == null) notes.tryEmit(ComposerNote.UNREADABLE) }) }
    }

    /** Prepares attachments in the app's scope: Back right after picking doesn't lose them – the draft is saved again once they are there (review). [then] after, whatever came of it. */
    private fun prepare(count: Int, then: () -> Unit = {}, work: suspend () -> List<OutgoingAttachment>) {
        preparing.update { it + count }
        app.appScope.launch(Dispatchers.IO) {
            try {
                val added = work()
                withContext(Dispatchers.Main) {
                    attachments.update { it + added }
                    // The screen left (or about to): the draft has them too
                    if (cleared || !visible.value) saveDraft()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't prepare an attachment: ${e.javaClass.simpleName}")
            } finally {
                preparing.update { it - count }
                runCatching { then() }
            }
        }
    }

    fun removeAttachment(attachment: OutgoingAttachment) {
        attachments.update { it - attachment }
        app.appScope.launch(Dispatchers.IO) { OutgoingFiles.remove(app, attachment) }
    }

    /**
     * A voice note being recorded (SPEC §4.5): since [startedAt] (`elapsedRealtime`), up to [limitMs] – what one MMS of the carrier's takes in the chosen quality.
     */
    data class Recording(val startedAt: Long, val limitMs: Long)

    private val recorder = VoiceRecorder(app)

    private val _recording = MutableStateFlow<Recording?>(null)
    val recording: StateFlow<Recording?> = _recording

    /** Settings › MMS as last read: the voice notes' quality at the moment a recording starts. */
    private val mmsSettings = app.preferences.mms.stateIn(viewModelScope, SharingStarted.Eagerly, MmsSettings())

    /** The mic tapped (the microphone allowed): records until [stopRecording], [cancelRecording] or the limit. False when the microphone can't be had. */
    fun startRecording(): Boolean {
        // A voice note isn't scheduled with a time chosen before (its chip hides while recording; review)
        scheduleAt.value = null
        if (recorder.recording) return true
        val now = limits.value
        val quality = mmsSettings.value.voiceQuality
        // At the limit the recorder calls back (on the main looper); the stop is posted, not run inside its listener
        val started = recorder.start(thread.value, quality, now) { viewModelScope.launch(Dispatchers.Main) { stopRecording() } }
        if (started) _recording.value = Recording(SystemClock.elapsedRealtime(), VoiceNotes.limitMs(now.budget, quality))
        return started
    }

    /** Stop (or the limit, or the screen left – SPEC §4.5: the preview kept): the note becomes the message's attachment, shown as the preview; one too short is dropped. */
    fun stopRecording() {
        if (!recorder.recording) return
        val note = recorder.stop(thread.value, limits.value)
        _recording.value = null
        if (note != null) {
            attachments.update { it + note }
            // The screen left (or about to): the draft has it too
            if (cleared || !visible.value) saveDraft()
        }
    }

    /** Delete while recording: nothing kept. */
    fun cancelRecording() {
        recorder.cancel()
        _recording.value = null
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
            claim(thread.value)
            // Another screen of the same conversation (the app, a bubble) may have saved its draft meanwhile: that one, rather than this one's old text (review)
            reloadDraft()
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
        // A subject shown but left empty isn't kept: it would come back as an empty field that never goes (review)
        val subjectText = subject.text.toString().takeIf { it.isNotBlank() }
        val attached = attachments.value
        app.appScope.launch(Dispatchers.IO) {
            runCatching {
                if (text.isBlank() && subjectText.isNullOrBlank() && attached.isEmpty()) {
                    app.drafts.delete(threadId)
                    draftStamp = 0L
                } else {
                    val draft = Draft.of(threadId, text, recipients, subjectText, if (attached.isEmpty()) "" else Json.encodeToString(attached))
                    app.drafts.put(draft)
                    draftStamp = draft.updatedAt
                }
            }
        }
    }

    /** The thread this screen says it shows, while it is resumed. */
    private var claimed: Long? = null

    /** This screen shows [threadId] now (one count of the app's: the app and a bubble may show it at once). */
    private fun claim(threadId: Long) {
        if (claimed == threadId) return
        claimed?.let(app::hiding)
        app.showing(threadId)
        claimed = threadId
    }

    /** Only the screen that said it is visible takes it back: Details shares the thread but never shows its messages. */
    private fun release() {
        claimed?.let(app::hiding)
        claimed = null
    }

    /** When the stored draft was last loaded or saved here: another screen's save since shows as a different time. */
    @Volatile
    private var draftStamp: Long = 0L

    /** Whether the first draft read is done (until then the load in `init` owns the field). */
    @Volatile
    private var draftLoaded = false

    /** The stored draft, when another screen of this conversation changed it since this one last loaded or saved it: its text, subject and attachments in place of this one's. */
    private fun reloadDraft() {
        if (!draftLoaded) return
        val threadId = thread.value
        viewModelScope.launch {
            val draft = withContext(Dispatchers.IO) { runCatching { app.drafts.get(threadId) }.getOrNull() }
            if ((draft?.updatedAt ?: 0L) == draftStamp) return@launch
            draftStamp = draft?.updatedAt ?: 0L
            field.setTextAndPlaceCursorAtEnd(draft?.text.orEmpty())
            subject.setTextAndPlaceCursorAtEnd(draft?.subject.orEmpty())
            attachments.value = draft?.let { runCatching { Json.decodeFromString<List<OutgoingAttachment>>(it.attachments) }.getOrNull() }.orEmpty()
        }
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

    override fun onCleared() {
        cleared = true
        // Never left recording: the screen's stop came first, this is only in case
        stopRecording()
        release()
    }

    companion object {
        /** The SIM row before the conversation's addresses are known. */
        private val ROW_UNREAD = RowRead(null)

        private const val TAG = "Conversation"
        const val PAGE = 50

        /** How long "Still no service" stays on a bubble. */
        private const val NOTICE_MS = 3_000L
    }
}

/** The text as an MMS carries it. */
internal fun mmsText(text: String): String = text.trim()

/** The subject as an MMS carries it: not blank, else none. */
internal fun mmsSubject(subject: String): String? = subject.trim().takeIf { it.isNotEmpty() }

/** Whether what the composer holds goes as MMS (SPEC §5.4.4): an attachment, a subject, or more parts than the carrier wants as SMS. */
internal fun isMms(text: String, subject: String, attached: List<OutgoingAttachment>, limits: MmsLimits): Boolean =
    attached.isNotEmpty() || mmsSubject(subject) != null || (limits.textThreshold > 0 && text.isNotEmpty() && SmsSender.length(text).parts > limits.textThreshold)

/** The MMS what the composer holds goes as – one function for the composer's count and for Send (review: they differed at the edge). */
internal fun packs(text: String, subject: String, attached: List<OutgoingAttachment>, limits: MmsLimits): List<List<Int>> =
    MmsPacking.pack(attached.map { it.size }, firstBytes(text, subject), limits.budget)

/** What the badge and the ring count: the attachments that can go (one too large stops Send, review: it showed an MMS more and a full ring). */
private fun sendable(attached: List<OutgoingAttachment>): List<OutgoingAttachment> = attached.filterNot { it.tooLarge }

/** What the text and the subject take in the first MMS. */
private fun firstBytes(text: String, subject: String): Long =
    mmsText(text).toByteArray(Charsets.UTF_8).size.toLong() + (mmsSubject(subject)?.toByteArray(Charsets.UTF_8)?.size ?: 0)

/** The composer's inputs before how the message goes is added (a flow combines five at most). */
private data class ComposerInputs(val text: String, val subject: String, val settings: SendingSettings, val attached: List<OutgoingAttachment>, val limits: MmsLimits)
