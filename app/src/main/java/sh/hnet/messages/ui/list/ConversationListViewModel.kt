package sh.hnet.messages.ui.list

import sh.hnet.messages.sched.ScheduledMessages
import sh.hnet.messages.model.RuleReason
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.concurrent.ConcurrentHashMap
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.data.ConversationFlags
import sh.hnet.messages.data.ConversationSim
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.data.DeleteQueue
import sh.hnet.messages.model.Conversation
import sh.hnet.messages.model.MuteFor
import sh.hnet.messages.model.Organizing
import sh.hnet.messages.model.RememberedSim
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.SimChoice
import sh.hnet.messages.model.Snippet
import sh.hnet.messages.model.Snippets
import sh.hnet.messages.model.Who
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Access

/**
 * One row of the list (SPEC §5.2.1), with its names already looked up.
 *
 * @param people The participants' contacts by address
 * @param member The name of the group member [snippet] names, when it does
 * @param pinned Pinned (SPEC §5.2.2): in the group at the top
 * @param muted Muted now (SPEC §5.10): the icon after its name
 */
data class ConversationRow(val conversation: Conversation, val people: Map<String, Person>, val snippet: Snippet, val member: String?, val sim: String? = null, val pinned: Boolean = false, val muted: Boolean = false, val rule: RuleReason? = null) {
    /** Its key for the app's flags: the address set. */
    val key: String get() = Conversations.key(conversation.addresses)
}

sealed interface ListState {
    data object Loading : ListState

    /** Not the default messaging app: nothing is read (SPEC §2.1). */
    data object NoRole : ListState

    data class Ready(val rows: List<ConversationRow>) : ListState
}

/** Which list a page shows: the conversations, Archive (SPEC §5.10) or the Blocked folder (§5.11). */
enum class ListFolder { HOME, ARCHIVE, BLOCKED }

/**
 * The conversation list: read from the provider when someone looks, again after every change of the messages or the contacts (debounced 300 ms), and when access may have changed (back on screen). By [folder]: the conversations (the pinned first), Archive's archived ones (SPEC §5.10), or the Blocked folder's caught ones (§5.11) – a caught conversation is only there. Conversations being deleted (Undo still waiting) are left out.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ConversationListViewModel(application: Application, private val folder: ListFolder = ListFolder.HOME) : AndroidViewModel(application) {
    private val app = application as MessagesApplication
    private val archive = folder == ListFolder.ARCHIVE

    /** Settings › Blocking's Remove after 30 days, for the folder's note. */
    val removeOld = app.preferences.blocking.map { it.removeOld }.distinctUntilChanged()

    /** Whether the app menu offers the Blocked folder: a rule is on, or something was caught. */
    val showBlocked: StateFlow<Boolean> = app.preferences.blocking.map { it.active }
        .combine(app.database.flags().observeAll().catch { emit(emptyList()) }) { active, flags -> active || flags.any { it.caught } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Bumped when the screen comes back: the role may have been given or taken meanwhile. */
    private val access = MutableStateFlow(0)

    /** A tick each minute while the list is watched. */
    private val minutes = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    /** The soonest scheduled message by conversation (its people's key), as read last with the drafts. */
    @Volatile
    private var soonest: Map<String, Long> = emptyMap()

    /** Whether anything is scheduled (the app menu's Scheduled, SPEC §5.13). */
    val anyScheduled: StateFlow<Boolean> = app.database.scheduled().observeAll().map { it.isNotEmpty() }.catch { emit(false) }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Rows read last, kept through a read that fails. */
    private var last: ListState.Ready? = null

    val state: StateFlow<ListState> = access.flatMapLatest {
        if (!Access.isDefaultSmsApp(app)) return@flatMapLatest flowOf(ListState.NoRole)
        merge(app.store.changes, app.people.changes).debounce(300).onStart { emit(Unit) }
            // Names and avatars change the rows; the swipes don't (review: a swipe's setting read every conversation again)
            .combine(app.preferences.display.map { it.lastFirst to it.avatarColors }.distinctUntilChanged()) { _, _ -> }
            .combine(app.drafts.observeAll()) { _, drafts -> drafts.associate { it.threadId to it.text.ifBlank { it.subject?.takeIf(String::isNotBlank) ?: if (it.attachments.isNotEmpty()) MMS_DRAFT else "" } } }
            // The soonest scheduled message of each conversation (SPEC §5.13): its snippet
            .combine(app.database.scheduled().observeAll().catch { emit(emptyList()) }) { drafts, scheduled -> soonest = scheduled.groupBy { ScheduledMessages.key(it) }.mapValues { (_, list) -> list.minOf { it.at } }; drafts }
            // Two SIMs: each conversation's SIM by name (SPEC §5.2.1), its remembered one else its newest message's
            .combine(app.simList) { drafts, sims -> drafts to sims }
            .combine(app.database.sims().observeAll().catch { emit(emptyList()) }) { (drafts, sims), remembered -> Triple(drafts, sims, remembered.associateBy { it.addresses }) }
            .mapLatest { (drafts, sims, remembered) -> read(drafts, sims, remembered) }
            // Pins, archive and mute, and the deletes waiting for their Undo: applied to what was read, without reading again
            .combine(app.database.flags().observeAll().catch { emit(emptyList()) }) { read, flags -> read to flags.associateBy { it.addresses } }
            .combine(app.deletes.hidden) { (read, flags), hidden -> Triple(read, flags, hidden) }
            // Once a minute too: a mute that ran out leaves the row (review)
            .combine(minutes) { (read, flags, hidden), _ -> arrange(read, flags, hidden) }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListState.Loading)

    private fun read(drafts: Map<Long, String>, sims: List<Sim>, remembered: Map<String, ConversationSim>): ListState = try {
        val rows = app.store.conversations().map { conversation ->
            val people = conversation.addresses.mapNotNull { address -> app.people.of(address)?.let { address to it } }.toMap()
            val snippet = Snippets.of(conversation.latest, conversation.group, drafts[conversation.threadId], soonest[Conversations.key(conversation.addresses)])
            // A group member's first name, for a reaction's snippet too (review)
            val who = (snippet as? Snippet.Content)?.who ?: (snippet as? Snippet.Reacted)?.who
            val member = (who as? Who.Member)?.address?.let { address ->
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

    /** The rows as this list shows them: archived or not, flags applied, pinned first (newest first among them, SPEC §5.2.2), those being deleted out. */
    private fun arrange(read: ListState, flags: Map<String, ConversationFlags>, hidden: Set<String>): ListState {
        if (read !is ListState.Ready) return read
        val now = System.currentTimeMillis()
        val stale = ArrayList<String>()
        val exempt = ArrayList<String>()
        val rows = read.rows.mapNotNull { row ->
            if (DeleteQueue.thread(row.conversation.threadId) in hidden) return@mapNotNull null
            // A thread without readable addresses has no flags (they would be shared by every such thread; review)
            val kept = flags[row.key]?.takeIf { row.key.isNotEmpty() }
            // Brought back by a newer message: its old archive time goes, or deleting that message would archive it again (review)
            if (kept?.archivedAt != null && !kept.archived(row.conversation.latest.date)) stale += row.key
            // The Blocked folder holds the caught ones; the list and Archive everything else (SPEC §5.11)
            // Caught, but a contact now or written to since (Add to contacts from the folder, a reply): back on the list (review)
            val freed = kept?.caught == true && (row.people.isNotEmpty() || row.conversation.latest.own)
            if (freed) exempt += row.key
            val caught = kept?.caught == true && !freed
            if (folder == ListFolder.BLOCKED) {
                if (!caught) return@mapNotNull null
                return@mapNotNull row.copy(muted = kept.muted(now), rule = kept.caughtBy?.let(RuleReason::decode))
            }
            if (caught) return@mapNotNull null
            if (kept?.archived(row.conversation.latest.date) == true != archive) return@mapNotNull null
            row.copy(pinned = folder == ListFolder.HOME && kept?.pinned == true, muted = kept?.muted(now) == true)
        }
        if (stale.isNotEmpty()) app.appScope.launch(Dispatchers.IO) { stale.forEach { key -> runCatching { app.database.flags().update(key) { it.copy(archivedAt = null) } } } }
        if (exempt.isNotEmpty()) app.appScope.launch(Dispatchers.IO) { exempt.forEach { key -> runCatching { app.screener.release(key) } } }
        return ListState.Ready(rows.filter { it.pinned } + rows.filter { !it.pinned })
    }


    /** Settings › Display: the swipes. */
    val display = app.preferences.display

    fun refreshAccess() {
        access.value++
    }

    private fun flagsLater(rows: List<ConversationRow>, change: (ConversationFlags) -> ConversationFlags) {
        app.appScope.launch(Dispatchers.IO) { rows.filter { it.key.isNotEmpty() }.forEach { row -> runCatching { app.database.flags().update(row.key, change) } } }
    }

    /** Pins [rows] (SPEC §5.2.2); false when that would make more than five, and nothing is pinned. */
    fun pin(rows: List<ConversationRow>, on: Boolean): Boolean {
        if (on) {
            val pinned = (state.value as? ListState.Ready)?.rows?.count { it.pinned } ?: 0
            if (!Organizing.canPin(pinned, rows.count { !it.pinned })) return false
        }
        flagsLater(rows) { it.copy(pinned = on) }
        return true
    }

    /** Archives [rows] (SPEC §5.10) as of their newest message – a later one brings them back –, unpinned; or brings them back. Returns its Undo, which puts every flag back as it was (a pin too; review). */
    fun archive(rows: List<ConversationRow>, on: Boolean): () -> Unit = FlagsUndo.change(app, rows.map { it.key }) { key, flags ->
        val row = rows.first { it.key == key }
        if (on) flags.copy(archivedAt = row.conversation.latest.date, pinned = false) else flags.copy(archivedAt = null)
    }

    /** "Not spam" (SPEC §5.11; owner, 1 Dec 2026: one step): [rows] leave the Blocked folder for the list and the rules never apply to them again. Returns its Undo. */
    fun notSpam(rows: List<ConversationRow>): () -> Unit = FlagsUndo.change(app, rows.map { it.key }) { _, flags -> flags.copy(caughtBy = null, caughtAt = null, notSpam = true) }

    /** Mutes [rows] for [time] (SPEC §5.10), or unmutes them (null); their notifications go. */
    fun mute(rows: List<ConversationRow>, time: MuteFor?) {
        val until = time?.until(System.currentTimeMillis())
        app.appScope.launch(Dispatchers.IO) {
            rows.forEach { row ->
                runCatching { app.database.flags().update(row.key) { it.copy(mutedUntil = until) } }
                if (until != null) MessageNotifications.cancelConversation(app, row.conversation.threadId)
            }
        }
    }

    /** Mark read or unread (SPEC §5.10): read, their notifications go; unread, each one's newest received message – [nothing] when none of them had any (only sent messages: there is nothing the system can mark; review). */
    fun markRead(rows: List<ConversationRow>, read: Boolean, nothing: () -> Unit = {}) {
        app.appScope.launch(Dispatchers.IO) {
            var marked = false
            rows.forEach { row ->
                runCatching {
                    if (read) {
                        app.store.markRead(row.conversation.threadId)
                        MessageNotifications.cancelConversation(app, row.conversation.threadId)
                        marked = true
                    } else if (app.store.markUnread(row.conversation.threadId)) {
                        marked = true
                    }
                }.onFailure { Log.w(TAG, "Couldn't mark a conversation: ${it.javaClass.simpleName}") }
            }
            if (!marked) withContext(Dispatchers.Main) { nothing() }
        }
    }

    /** Mark all as read (SPEC §5.2.5): the messages it made read, for Undo; empty when it failed. */
    suspend fun markAllRead(): Set<String> = withContext(Dispatchers.IO) {
        runCatching {
            val keys = app.store.unreadKeys()
            app.store.markAllRead()
            MessageNotifications.cancelAll(app)
            keys
        }.getOrDefault(emptySet())
    }

    fun undoMarkAllRead(keys: Set<String>) {
        app.appScope.launch(Dispatchers.IO) { runCatching { app.store.markUnread(keys) } }
    }

    private companion object {
        const val TAG = "ConversationList"
    }
}

/** A draft of attachments alone, on the list: what it is (the same word in every language). */
private const val MMS_DRAFT = "MMS"

/** Flag changes with their Undo: what each conversation had before is kept and put back exactly. */
object FlagsUndo {
    fun change(app: MessagesApplication, keys: List<String>, change: (String, ConversationFlags) -> ConversationFlags): () -> Unit {
        val before = ConcurrentHashMap<String, ConversationFlags>()
        val job = app.appScope.launch(Dispatchers.IO) {
            keys.filter { it.isNotEmpty() }.forEach { key ->
                runCatching {
                    before[key] = app.database.flags().get(key) ?: ConversationFlags(key)
                    app.database.flags().update(key) { change(key, it) }
                }
            }
        }
        return {
            app.appScope.launch(Dispatchers.IO) {
                job.join()
                before.forEach { (key, flags) -> runCatching { if (flags.empty) app.database.flags().delete(listOf(key)) else app.database.flags().put(flags) } }
            }
        }
    }
}
