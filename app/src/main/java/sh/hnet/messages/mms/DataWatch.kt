package sh.hnet.messages.mms

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.phone.MobileData
import sh.hnet.messages.phone.Sims

/**
 * MMS waiting for mobile data – sent or downloaded – go the moment it can carry them again, while the app's process lives, wherever the user is (owner, 1 Dec 2026: as SMS waiting for service, [sh.hnet.messages.sms.ServiceWatch]; before, only an open conversation did it). Every SIM is watched – its mobile data switch and its service, as an MMS waits for either ([MobileData.ready]) – from the first MMS that waits until none does; the state on starting counts too, so a change just before isn't lost (review). [MmsJob] remains for when the process is gone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DataWatch(private val app: MessagesApplication) {
    private var job: Job? = null

    /** Raised by every [start]: a stop decided on an older count gives way to a start since (review: an MMS settling meanwhile was left unwatched). */
    private var starts = 0L

    /** Watches every SIM, once; each start (another MMS waiting) is counted, so the watch can't stop under it. */
    @Synchronized
    fun start() {
        starts++
        if (job?.isActive == true) return
        job = app.appScope.launch(Dispatchers.IO) {
            app.simList
                // The pretend second SIM is the real one's: watched once
                .map { sims -> sims.map { Sims.real(it.subId) }.distinct() }
                .distinctUntilChanged()
                .flatMapLatest { subs -> if (subs.isEmpty()) emptyFlow() else merge(*subs.map { sub -> MobileData.ready(app, sub).filter { it } }.toTypedArray()) }
                .collect { sendWaiting() }
        }
    }

    private suspend fun sendWaiting() {
        val before = synchronized(this) { starts }
        runCatching { app.mmsSender.retryWaiting() }.onFailure { Log.w(TAG, "Couldn't send the waiting MMS: ${it.javaClass.simpleName}") }
        runCatching { app.mms.retryWaiting() }.onFailure { Log.w(TAG, "Couldn't download the waiting MMS: ${it.javaClass.simpleName}") }
        // Nothing left waiting for data, and nothing started waiting since: no reason to watch
        if (runCatching { app.meta.waitingForData() }.getOrDefault(1) == 0) {
            synchronized(this) {
                if (starts == before) {
                    job?.cancel()
                    job = null
                }
            }
        }
    }

    private companion object {
        const val TAG = "DataWatch"
    }
}
