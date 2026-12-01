package sh.hnet.messages.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Whether mobile data is on for a SIM: an MMS waiting for it is tried again when it comes back. Followed through the SIM's user mobile data callback (READ_PHONE_STATE, granted with the SMS role); true when it can't be told. Never a reason not to try: the SIM's "MMS without mobile data" setting (a system API the app can't read) lets MMS go with it off, so only the system's answer tells.
 */
object MobileData {
    /** Whether an MMS could go now, near what [ready] tells: the switch on and the phone not in airplane mode (its service state would need location access); true when it can't be told. */
    fun readyNow(context: Context, subId: Int?): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 0 && isOn(context, subId)

    /** Whether it is on now, for [subId] or the default SIM; true when it can't be told. */
    fun isOn(context: Context, subId: Int?): Boolean {
        val base = context.getSystemService(TelephonyManager::class.java) ?: return true
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return true
        val telephony = if (subId != null && SubscriptionManager.isValidSubscriptionId(subId)) base.createForSubscriptionId(subId) else base
        return runCatching { telephony.isDataEnabled }.getOrDefault(true)
    }

    fun enabled(context: Context, subId: Int?): Flow<Boolean> = callbackFlow {
        val base = context.getSystemService(TelephonyManager::class.java)
        if (base == null || context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            trySend(true)
            awaitClose { }
            return@callbackFlow
        }
        val telephony = if (subId != null && SubscriptionManager.isValidSubscriptionId(subId)) base.createForSubscriptionId(subId) else base
        trySend(runCatching { telephony.isDataEnabled }.getOrDefault(true))
        val callback = object : TelephonyCallback(), TelephonyCallback.UserMobileDataStateListener {
            override fun onUserMobileDataStateChanged(enabled: Boolean) {
                trySend(enabled)
            }
        }
        val registered = runCatching { telephony.registerTelephonyCallback(context.mainExecutor, callback) }.isSuccess
        awaitClose { if (registered) runCatching { telephony.unregisterTelephonyCallback(callback) } }
    }.distinctUntilChanged()

    /**
     * Whether an MMS can go over a SIM's mobile data now: its switch on and the SIM in service (an MMS waits for both: "data disabled", or "no data network" in airplane mode or without coverage – review). Emitted once both are known, the current state first; false without the phone permission (nothing to watch).
     */
    fun ready(context: Context, subId: Int?): Flow<Boolean> = callbackFlow {
        val base = context.getSystemService(TelephonyManager::class.java)
        if (base == null || context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            trySend(false)
            awaitClose { }
            return@callbackFlow
        }
        val telephony = if (subId != null && SubscriptionManager.isValidSubscriptionId(subId)) base.createForSubscriptionId(subId) else base
        var enabled = runCatching { telephony.isDataEnabled }.getOrDefault(true)
        var inService: Boolean? = null
        fun send() = inService?.let { trySend(enabled && it) }
        val callback = object : TelephonyCallback(), TelephonyCallback.UserMobileDataStateListener, TelephonyCallback.ServiceStateListener {
            override fun onUserMobileDataStateChanged(on: Boolean) {
                enabled = on
                send()
            }

            override fun onServiceStateChanged(state: ServiceState) {
                inService = state.state == ServiceState.STATE_IN_SERVICE
                send()
            }
        }
        val registered = runCatching { telephony.registerTelephonyCallback(context.mainExecutor, callback) }.isSuccess
        if (!registered) trySend(enabled)
        awaitClose { if (registered) runCatching { telephony.unregisterTelephonyCallback(callback) } }
    }.distinctUntilChanged()
}
