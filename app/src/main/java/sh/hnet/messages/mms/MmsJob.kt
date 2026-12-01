package sh.hnet.messages.mms

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication

/**
 * MMS downloads and sends that wait (LOGIKA §8, SPEC §5.8): for mobile data, or for another try after the carrier was unreachable. Run after a delay that grows with the tries, with no network condition: JobScheduler weighs only the default network (Wi-Fi at home), while MmsService brings up the carrier's MMS connection itself, so a cellular condition would never be met on Wi-Fi. Each run tries every waiting MMS again; failures schedule it again. Two ids taken in turn, as [sh.hnet.messages.sms.QueueJob]: a run that is ending still holds its id. Not kept over a restart of the phone: the app's next start (any message, opening it) schedules it.
 */
class MmsJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as MessagesApplication
        work = app.appScope.launch(Dispatchers.IO) {
            try {
                app.mms.retryWaiting()
                app.mmsSender.retryWaiting()
            } catch (_: Exception) {
                // retryWaiting schedules the next run itself when an MMS couldn't be tried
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
        private val JOB_IDS = listOf(2001, 2002)

        /** Schedules the next try after [delayMs] under a free id: one waits at a time (it takes every waiting MMS); one more while a run ends. */
        @Synchronized
        fun schedule(context: Context, delayMs: Long) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val waiting = JOB_IDS.count { scheduler.getPendingJob(it) != null && scheduler.getPendingJobReason(it) != JobScheduler.PENDING_JOB_REASON_EXECUTING }
            if (waiting >= 1) return
            val id = JOB_IDS.firstOrNull { scheduler.getPendingJob(it) == null } ?: return
            scheduler.schedule(JobInfo.Builder(id, ComponentName(context, MmsJob::class.java)).setMinimumLatency(delayMs).build())
        }
    }
}
