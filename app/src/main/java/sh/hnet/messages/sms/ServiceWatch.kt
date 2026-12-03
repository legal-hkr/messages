package sh.hnet.messages.sms

import kotlinx.coroutines.withContext
import android.telephony.ServiceState
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication

/**
 * Messages waiting for service go the moment it comes back, while the app's process lives (the owner, 30 Nov 2026: after airplane mode one waiting message stayed for minutes): the phone's service state is watched from the first message that waits until none does. [QueueJob] remains for when the process is gone, as JobScheduler can't wait for service.
 */
class ServiceWatch(private val app: MessagesApplication) {
    private var callback: TelephonyCallback? = null
    private var inService = false

    /** Watches the service state, once; the first state given (on registering) already sends what waits if there is service. */
    @Synchronized
    fun start() {
        if (callback != null) return
        val telephony = app.getSystemService(TelephonyManager::class.java) ?: return
        val watching = object : TelephonyCallback(), TelephonyCallback.ServiceStateListener {
            override fun onServiceStateChanged(state: ServiceState) = changed(state.state == ServiceState.STATE_IN_SERVICE)
        }
        try {
            telephony.registerTelephonyCallback(app.mainExecutor, watching)
            callback = watching
        } catch (e: SecurityException) {
            Log.w(TAG, "Couldn't watch the service state: ${e.javaClass.simpleName}")
        }
    }

    @Synchronized
    fun stop() {
        val watching = callback ?: return
        app.getSystemService(TelephonyManager::class.java)?.unregisterTelephonyCallback(watching)
        callback = null
        inService = false
    }

    private fun changed(now: Boolean) {
        val back = now && !inService
        inService = now
        if (!back) return
        app.appScope.launch(Dispatchers.IO) {
            // Nothing left waiting: no reason to watch
            // The role gone meanwhile (its SMS permission with it): stopped rather than failing on every change (review)
            if (!runCatching { QueueJob.sendWaiting(app) }.getOrDefault(false)) withContext(Dispatchers.Main) { stop() }
        }
    }

    private companion object {
        const val TAG = "ServiceWatch"
    }
}
