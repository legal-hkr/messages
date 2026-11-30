package sh.hnet.messages.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.AccessNetworkConstants
import android.telephony.CarrierConfigManager
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

/**
 * The phone's state for the conversation list's problem cards (SPEC §5.18), Dialer's watcher (its phone/PhoneStateWatcher.kt, kept in step): the service state of every active SIM from Telephony's callback (no permission
 * needed for it), airplane mode from the global setting, each slot's SIM state read again with every change. With two SIMs a card shows only
 * when neither can send (one SIM off is no card). Without the phone permission the SIMs can't be listed: the default one alone.
 * A phone without messaging has no problems to show. Over Wi-Fi the carrier's IMS carries SMS where it offers Wi-Fi calling (Orange does, `:diag`).
 */
class PhoneStateWatcher(private val context: Context) {

    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptionManager = context.getSystemService(SubscriptionManager::class.java)

    /** One SIM's watch: its own TelephonyManager and callback, and the service state it last told (null until it has). */
    private class Watch(val telephony: TelephonyManager, val callback: TelephonyCallback) {
        var service: ServiceState? = null
    }

    fun signals(): Flow<PhoneSignals?> = callbackFlow {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_MESSAGING)) {
            trySend(null)
            awaitClose { }
            return@callbackFlow
        }
        // By subscription id; DEFAULT when the SIMs can't be listed
        val watches = HashMap<Int, Watch>()
        // A listener's call already on its way when the flow closes registers nothing more
        var closed = false
        // The service states come from Telephony at once on registering, but not always without a SIM: the SIM's own problems are told
        // without waiting, the rest waits for the first state (a guess would flash "No service"), and for the others while none is in service
        fun emit() {
            if (closed) return
            val sim = PhoneProblems.simOf(slots())
            val states = watches.map { (id, watch) -> id to watch.service }
            val told = states.mapNotNull { (id, state) -> state?.let { id to it } }
            val inService = told.any { (_, state) -> state.state == ServiceState.STATE_IN_SERVICE }
            if (sim != SimCard.ABSENT && sim != SimCard.LOCKED && (told.isEmpty() || told.size < states.size && !inService)) return
            val wifi = told.any { (id, state) -> wifiCalling(state) && WifiCalling.offered(context, if (id == DEFAULT) voiceSubscription() else id) }
            trySend(PhoneSignals(airplaneMode = airplaneMode(), sim = sim, inService = inService, wifiCalling = wifi))
        }
        fun watch(id: Int) {
            val manager = if (id == DEFAULT) telephony else telephony.createForSubscriptionId(id)
            lateinit var watch: Watch
            val callback = object : TelephonyCallback(), TelephonyCallback.ServiceStateListener {
                override fun onServiceStateChanged(state: ServiceState) {
                    watch.service = state
                    emit()
                }
            }
            watch = Watch(manager, callback)
            watches[id] = watch
            manager.registerTelephonyCallback(context.mainExecutor, callback)
        }
        // The SIMs in the phone now: a watch for each new one, none for one gone
        fun follow() {
            if (closed) return
            val ids = activeSubscriptions()?.takeIf { it.isNotEmpty() } ?: listOf(DEFAULT)
            for (gone in watches.keys - ids.toSet()) watches.remove(gone)?.let { it.telephony.unregisterTelephonyCallback(it.callback) }
            for (id in ids) if (id !in watches) watch(id)
        }
        val airplane = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = emit()
        }
        // A SIM put in or taken out changes the subscriptions: they are followed again and every slot's state read again
        val subscriptions = object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() {
                follow()
                emit()
            }
        }
        // The carrier's config (whether it offers Wi-Fi calling) comes some time after the boot or a new SIM
        val carrierConfig = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = emit()
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.AIRPLANE_MODE_ON), false, airplane)
        follow()
        subscriptionManager.addOnSubscriptionsChangedListener(context.mainExecutor, subscriptions)
        // Sent by the phone process, not the system's own: an exported receiver, for a broadcast only the system may send
        context.registerReceiver(carrierConfig, IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED), Context.RECEIVER_EXPORTED)
        emit()
        awaitClose {
            closed = true
            for (watch in watches.values) watch.telephony.unregisterTelephonyCallback(watch.callback)
            watches.clear()
            subscriptionManager.removeOnSubscriptionsChangedListener(subscriptions)
            context.contentResolver.unregisterContentObserver(airplane)
            context.unregisterReceiver(carrierConfig)
        }
    }
        // Its watches are kept and changed on the main thread (the callbacks come there), whoever collects it
        .flowOn(Dispatchers.Main.immediate)
        .distinctUntilChanged()

    /** The active SIMs' subscription ids; null without the phone permission (or telephony). */
    // MissingPermission: READ_PHONE_STATE is checked first
    @SuppressLint("MissingPermission")
    private fun activeSubscriptions(): List<Int>? {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return null
        return try {
            subscriptionManager.activeSubscriptionInfoList.orEmpty().map { it.subscriptionId }
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Each slot's SIM, read now (no permission needed). */
    private fun slots(): List<SimCard> = (0 until telephony.activeModemCount.coerceAtLeast(1)).map { slot ->
        try {
            simCard(telephony.getSimState(slot))
        } catch (_: RuntimeException) {
            SimCard.OTHER
        }
    }

    private fun airplaneMode() = Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

    private fun simCard(state: Int): SimCard = when (state) {
        TelephonyManager.SIM_STATE_READY -> SimCard.READY
        TelephonyManager.SIM_STATE_ABSENT -> SimCard.ABSENT
        // Network-locked SIMs are not "unlock it with the PIN": no card of their own
        TelephonyManager.SIM_STATE_PIN_REQUIRED, TelephonyManager.SIM_STATE_PUK_REQUIRED -> SimCard.LOCKED
        else -> SimCard.OTHER
    }

    /** The SIM messages go out on: the default for SMS, else the default one. */
    private fun voiceSubscription(): Int = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf(SubscriptionManager::isValidSubscriptionId) ?: SubscriptionManager.getDefaultSubscriptionId()

    /**
     * The packet registration over Wi-Fi (`iwlan`) the carrier's IMS rides on: on the owner's phone it stays in airplane mode with Wi-Fi and goes without it.
     * It stands whenever Wi-Fi is the default network (AOSP's IwlanNetworkService), so it counts only with a carrier that offers Wi-Fi calling; the user's switch can't be read.
     */
    private fun wifiCalling(state: ServiceState): Boolean = state.networkRegistrationInfoList.any {
        it.transportType == AccessNetworkConstants.TRANSPORT_TYPE_WLAN && it.domain and NetworkRegistrationInfo.DOMAIN_PS != 0 && it.isNetworkRegistered
    }

    private companion object {
        /** The default SIM's watch, when the SIMs can't be listed. */
        const val DEFAULT = Int.MIN_VALUE
    }
}
