package sh.hnet.messages.blocking

import sh.hnet.messages.sched.ScheduledMessages
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.phone.Access

/**
 * The Blocked folder's removal (SPEC §5.11, LOGIKA §10 and D2): once a day, when Remove after 30 days is on (the default), the caught conversations' messages older than 30 days are deleted from the system's storage; a conversation left empty goes with its flags.
 */
class BlockedCleanupJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as MessagesApplication
        work = app.appScope.launch(Dispatchers.IO) {
            try {
                clean(app)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't clean the Blocked folder: ${e.javaClass.simpleName}")
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val TAG = "BlockedCleanup"
        private const val JOB_ID = 3001
        private const val DAY_MS = 24 * 60 * 60_000L
        const val KEEP_MS = 30 * DAY_MS

        /**
         * In the caught conversations, the received messages that came since they were caught and are older than 30 days go (never the user's own, what came before, or a locked one – review), with the app's own rows about them; a conversation left empty goes with its flags. Caught flags of conversations that are gone go too (they would catch a new conversation with the number at once). Only when the setting is on and the app is the default SMS app.
         */
        suspend fun clean(app: MessagesApplication, now: Long = System.currentTimeMillis()) {
            if (!Access.isDefaultSmsApp(app)) return
            val caught = app.database.flags().all().filter { it.caught }.associateBy { it.addresses }
            if (caught.isEmpty()) return
            val conversations = app.store.conversations()
            val present = conversations.mapTo(HashSet()) { Conversations.key(it.addresses) }
            caught.keys.filter { it !in present }.takeIf { it.isNotEmpty() }?.let { app.database.flags().delete(it) }
            if (!app.preferences.blocking.first().removeOld) return
            conversations.forEach { conversation ->
                val key = Conversations.key(conversation.addresses)
                val flags = caught[key] ?: return@forEach
                // Exempt meanwhile (a contact now, written to): to the list, nothing removed
                conversation.addresses.singleOrNull()?.let { address ->
                    if (app.screener.exempt(conversation.threadId, address)) {
                        app.screener.release(key)
                        return@forEach
                    }
                }
                val (deleted, left) = app.store.deleteCaught(conversation.threadId, flags.caughtAt ?: 0L, now - KEEP_MS)
                if (deleted.isNotEmpty()) {
                    app.database.meta().deleteAll(deleted + deleted.map { ScheduledMessages.lateKey(it) })
                    app.database.sending().delete(deleted.filter { it.startsWith("sms:") }.mapNotNull { it.removePrefix("sms:").toLongOrNull() })
                }
                if (!left) app.database.flags().delete(listOf(key))
            }
        }

        /** The daily run, scheduled once (at every start; kept while it is there). */
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, BlockedCleanupJob::class.java)).setPeriodic(DAY_MS).setPersisted(false).build())
        }
    }
}
