package sh.hnet.messages.sms

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.model.SendResults

/**
 * Messages waiting for service (LOGIKA §6): tried again after 1, 5, 15 minutes and then every hour, until one goes (JobScheduler: service is no condition it can wait for). While the process lives, [ServiceWatch] sends them as soon as service is back, and any message that goes takes the waiting ones with it. The SMS role exempts the app from background limits, so the job isn't held back. Each run sends every waiting message again; those that still find no service come back and schedule the next run. Two job ids take turns: a run is still registered with the system while it ends, so the next one is scheduled under the other id.
 */
class QueueJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as MessagesApplication
        work = app.appScope.launch(Dispatchers.IO) {
            try {
                // Nothing left waiting (sent, deleted): the next wait starts over at a minute
                if (!sendWaiting(app)) succeeded(app)
            } catch (_: Exception) {
                // The role gone, or the provider refused: the next waiting message schedules again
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
        private val JOB_IDS = listOf(1001, 1002)
        private const val ATTEMPT = "queue_attempt"

        private fun Context.state() = getSharedPreferences("queue", Context.MODE_PRIVATE)

        /** Schedules the next try under a free id: one waits at a time; one more while a run ends. */
        @Synchronized
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val busy = JOB_IDS.map { scheduler.getPendingJob(it) != null }
            // A try already waits (not the run that is ending): it takes this message too
            if (busy.count { it } >= 1 && !running(scheduler)) return
            val id = JOB_IDS.firstOrNull { scheduler.getPendingJob(it) == null } ?: return
            val attempt = context.state().getInt(ATTEMPT, 0)
            context.state().edit { putInt(ATTEMPT, attempt + 1) }
            val job = JobInfo.Builder(id, ComponentName(context, QueueJob::class.java))
                .setMinimumLatency(SendResults.retryDelayMs(attempt))
                .build()
            scheduler.schedule(job)
        }

        /** Whether the registered job is the one running now (its minimum latency has passed), not one still waiting. */
        private fun running(scheduler: JobScheduler): Boolean =
            JOB_IDS.any { id -> scheduler.getPendingJob(id) != null && scheduler.getPendingJobReason(id) == JobScheduler.PENDING_JOB_REASON_EXECUTING }

        /** Sends every waiting message again, oldest first (each taken once, whoever else sends it meanwhile). Returns whether any waited. */
        suspend fun sendWaiting(app: MessagesApplication): Boolean {
            val waiting = app.store.queued()
            waiting.forEach { app.sender.retry(it) }
            return waiting.isNotEmpty()
        }

        /** A message went, or none waits: the next wait starts over at a minute. */
        fun succeeded(context: Context) {
            if (context.state().getInt(ATTEMPT, 0) != 0) context.state().edit { putInt(ATTEMPT, 0) }
        }
    }
}
