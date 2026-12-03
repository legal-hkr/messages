package sh.hnet.messages

import kotlinx.coroutines.CoroutineExceptionHandler
import sh.hnet.messages.backup.BackupManager
import sh.hnet.messages.sched.ScheduledMessages
import sh.hnet.messages.share.Shared
import sh.hnet.messages.blocking.BlockedCleanupJob
import sh.hnet.messages.blocking.Screener
import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import sh.hnet.messages.contacts.People
import sh.hnet.messages.data.BlockedNumbers
import sh.hnet.messages.data.DeleteQueue
import sh.hnet.messages.data.DraftDao
import sh.hnet.messages.data.MessageMetaDao
import sh.hnet.messages.data.MessagesDatabase
import sh.hnet.messages.data.SendingDao
import sh.hnet.messages.mms.DataWatch
import sh.hnet.messages.mms.MmsDownloads
import sh.hnet.messages.mms.MmsSender
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.SendOutcome
import sh.hnet.messages.model.Sim
import sh.hnet.messages.notify.ConversationShortcuts
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Access
import sh.hnet.messages.phone.Sims
import sh.hnet.messages.provider.MessageStore
import sh.hnet.messages.sms.FlashMessages
import sh.hnet.messages.sms.QueueJob
import sh.hnet.messages.sms.ServiceWatch
import sh.hnet.messages.sms.SimPicker
import sh.hnet.messages.sms.SmsSender

class MessagesApplication : Application() {
    /** Work that outlives a screen; lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, e -> Log.e("Messages", "Background work failed: ${e.javaClass.simpleName}") })

    val preferences: Preferences by lazy { Preferences(this) }

    val store: MessageStore by lazy { MessageStore(this) }

    val people: People by lazy { People(this) }

    val database: MessagesDatabase by lazy { MessagesDatabase.get(this) }

    val drafts: DraftDao get() = database.drafts()

    val meta: MessageMetaDao get() = database.meta()

    val sending: SendingDao get() = database.sending()

    /** Sends the waiting messages when service comes back, while the process lives. */
    val serviceWatch: ServiceWatch by lazy { ServiceWatch(this) }

    val sender: SmsSender by lazy { SmsSender(this) }

    /** The phone's SIMs, one watch for the whole app (every screen and its model share it; reading them is a call to another process per SIM). */
    val simList: Flow<List<Sim>> by lazy {
        Sims.changes(this).flowOn(Dispatchers.IO).shareIn(appScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    }

    /** Receiving MMS: notifications, downloads, their answers. */
    val mms: MmsDownloads by lazy { MmsDownloads(this) }

    /** Sending MMS (2b): the outbox through the system's MmsService. */
    val mmsSender: MmsSender by lazy { MmsSender(this) }

    /** Sends and downloads the MMS waiting for mobile data when it is switched on, while the process lives. */
    val dataWatch: DataWatch by lazy { DataWatch(this) }

    /** The SIM each conversation sends with. */
    val sims: SimPicker by lazy { SimPicker(this) }

    /** The system refused an SMS for want of room (LOGIKA §7): the list's card shows until a message comes in again or there is room. In memory only: after a restart the next refusal says it again. */
    val memoryFull = MutableStateFlow(false)

    /** Scheduled messages and their alarms (SPEC §5.13). */
    val scheduled: ScheduledMessages by lazy { ScheduledMessages(this) }

    /** The app's own blocking rules applied to received messages (SPEC §5.11). */
    val screener: Screener by lazy { Screener(this) }

    /** The system's blocked list (SPEC §5.11), shared with Dialer. */
    val blocked: BlockedNumbers by lazy { BlockedNumbers(this, appScope) }

    /** Backup and restore (LOGIKA §14). */
    val backup: BackupManager by lazy { BackupManager(this, getSharedPreferences("backup", MODE_PRIVATE)) }

    val deletes: DeleteQueue by lazy {
        DeleteQueue(appScope, store, database, threadsDeleted = { ids, keys ->
            appScope.launch(Dispatchers.IO) {
                // A thread a message came into during the Undo stays (`deleteThreads` takes the rows there were when it was asked): its notification is that message's (review)
                val gone = ids.filter { runCatching { !store.hasMessages(it) }.getOrDefault(true) }
                gone.forEach { MessageNotifications.cancelConversation(this@MessagesApplication, it, keepBubble = false) }
                // A deleted conversation's scheduled messages go too (they would bring it back), by its people – a scheduled message's thread id may be stale (review)
                val goneKeys = gone.mapNotNull { keys[it] }.toSet()
                runCatching { scheduled.removeForKeys(goneKeys) }
            }
        }) { ConversationShortcuts.prune(this, store) }
    }

    /** Texts of `sms:` links waiting for their conversation's composer, by thread (SPEC §3.2): taken by the conversation when it shows, never sent by themselves. */
    val pendingBodies = MutableStateFlow<Map<Long, String>>(emptyMap())

    /** Shared content waiting for its conversation's composer, by the opening's token (`Screen.Conversation.delivery`): taken only by the conversation opened for it – not by another window's copy of the same conversation (review). */
    val pendingShares = MutableStateFlow<Map<Long, Shared>>(emptyMap())

    /** A scheduled message to put back into its conversation's composer (the Scheduled page's Edit), by the opening's token. */
    val pendingEdits = MutableStateFlow<Map<Long, Long>>(emptyMap())

    /** The conversations on screen right now (resumed), each with how many screens show it – the app and a bubble may at once (review) –, whose new messages need no notification (SPEC §5.12). */
    private val visibleThreads = HashMap<Long, Int>()

    fun showing(threadId: Long) = synchronized(visibleThreads) { visibleThreads.merge(threadId, 1, Int::plus) }

    fun hiding(threadId: Long) = synchronized(visibleThreads) { visibleThreads.computeIfPresent(threadId) { _, n -> (n - 1).takeIf { it > 0 } } }

    /** Whether [threadId] is on a screen now (the app's or a bubble's). */
    fun isVisible(threadId: Long): Boolean = synchronized(visibleThreads) { (visibleThreads[threadId] ?: 0) > 0 }

    /** How each try of a message ended (its id and the outcome), for a screen that waits on a retry it asked for. */
    val sendResults = MutableSharedFlow<Pair<Long, SendOutcome>>(extraBufferCapacity = 16)

    override fun onCreate() {
        PhoneNumbers.homeRegion = systemRegion()
        super.onCreate()
        // The debug build's pretend SIMs, if its test receiver set any (a release build has none)
        Sims.restorePretend(this)
        MessageNotifications.createChannels(this)
        // The Blocked folder's daily removal of what is older than 30 days
        BlockedCleanupJob.schedule(this)
        // Scheduled messages: their alarms set again (a reboot or an update dropped them), what is due sent
        appScope.launch(Dispatchers.IO) { if (Access.isDefaultSmsApp(this@MessagesApplication)) runCatching { scheduled.resume() } }
        // Messages left waiting for service by an earlier run (the job doesn't outlive a reboot): tried again soon; messages whose radio answer never came (a restart, a crash) become failed, to be sent again
        appScope.launch(Dispatchers.IO) {
            try {
                QueueJob.sweepOutbox(this@MessagesApplication)
                if (store.queued().isNotEmpty()) {
                    QueueJob.schedule(this@MessagesApplication)
                    serviceWatch.start()
                }
            } catch (_: Exception) {
                // Without the role nothing can be sent anyway
            }
        }
        // Flash messages left unanswered (the process ended, the phone restarted): their notifications back, the way to their window; shortcuts of conversations gone meanwhile dropped
        appScope.launch(Dispatchers.IO) {
            runCatching { FlashMessages.all(this@MessagesApplication).forEach { (id, flash) -> MessageNotifications.showFlash(this@MessagesApplication, people, id, flash) } }
            ConversationShortcuts.prune(this@MessagesApplication, store)
        }
        // MMS notifications kept from before (stages 1a–1b, or refused at the time) and downloads cut short
        appScope.launch(Dispatchers.IO) {
            if (Access.isDefaultSmsApp(this@MessagesApplication)) {
                runCatching { mms.start() }.onFailure { Log.w("Messages", "Couldn't take the waiting MMS: ${it.javaClass.simpleName}") }
                runCatching { mmsSender.start() }.onFailure { Log.w("Messages", "Couldn't take the outgoing MMS: ${it.javaClass.simpleName}") }
                // MMS left waiting for mobile data by an earlier run: watched again
                if (runCatching { meta.waitingForData() }.getOrDefault(0) > 0) dataWatch.start()
                // Attachment files no draft uses any more (a conversation deleted with its draft)
                runCatching { OutgoingFiles.tidy(this@MessagesApplication, drafts.all(), database.scheduled().all(), scheduled.busyFiles()) }
                runCatching { OutgoingFiles.tidyCaptures(this@MessagesApplication) }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The phone's region setting may have changed
        PhoneNumbers.homeRegion = systemRegion()
    }

    companion object {
        /** A message this long in the outbox lost its radio answer: sending takes seconds, a slow network a minute or two. */
        const val STALE_OUTBOX_MS = 10 * 60_000L
    }

    /** The region of the phone's first language (not the app's own language, which may have none). */
    private fun systemRegion(): String? = Resources.getSystem().configuration.locales[0]?.country?.takeIf { it.length == 2 }
}
