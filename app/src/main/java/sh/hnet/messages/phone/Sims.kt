package sh.hnet.messages.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.PhoneNumberUtils
import android.telephony.SubscriptionManager
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.SimChoice

/**
 * The phone's SIMs that can send SMS now (SPEC §5.4.5): the active subscriptions in slot order, with the names the user gave them in the system. Read with the phone permission the SMS role grants; without it none (the system's default is used). The debug build can add a pretend second SIM ([pretendSecond]), so two SIMs can be seen on a phone with one: it sends through the real one.
 */
object Sims {
    /** The pretend second SIM's id: no real subscription has it. */
    const val PRETEND_ID = 999_999

    /** The debug build's pretend second SIM, on or off (only its test receiver sets it). */
    val pretendSecond = MutableStateFlow(false)

    /** The debug build's pretend "ask every time" in the system: no default SIM for SMS (only its test receiver sets it). */
    @Volatile
    var pretendNoDefault = false

    /** The debug build's pretend SIMs are kept across the app's restarts (the system ends its process at will); a release build never writes them, so this finds nothing. */
    private fun Context.pretend() = getSharedPreferences("debug_sims", Context.MODE_PRIVATE)

    /** At the app's start: the pretend SIMs as the test receiver last set them. */
    fun restorePretend(context: Context) {
        val kept = context.pretend()
        pretendNoDefault = kept.getBoolean(NO_DEFAULT, false)
        pretendSecond.value = kept.getBoolean(SECOND, false)
    }

    /** The test receiver's switch (the debug build only): [second] and [noDefault], kept for the next start. */
    fun setPretend(context: Context, second: Boolean, noDefault: Boolean) {
        context.pretend().edit {
            putBoolean(SECOND, second)
            putBoolean(NO_DEFAULT, noDefault)
        }
        pretendNoDefault = noDefault
        pretendSecond.value = second
    }

    private const val SECOND = "second"
    private const val NO_DEFAULT = "no_default"

    /**
     * Who a message to [addresses] goes to: without the phone's own numbers – a group MMS that came while the SIM's own number was unknown keeps it among its people (SPEC §5.6, review: a group MMS went to oneself too). All of them when that would leave none. Blocking (the SIMs are read).
     */
    fun withoutOwn(context: Context, addresses: List<String>): List<String> {
        val own = active(context).mapNotNull { it.number }
        if (own.isEmpty() || addresses.size < 2) return addresses
        val region = Region.of(context).lowercase()
        return addresses.filter { address -> own.none { PhoneNumberUtils.areSamePhoneNumber(it, address, region) } }.ifEmpty { addresses }
    }

    /** The SIMs now, in slot order. Blocking (a call to the phone process): off the main thread. */
    // MissingPermission: READ_PHONE_STATE is checked first
    @SuppressLint("MissingPermission")
    fun active(context: Context): List<Sim> {
        val real = if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            emptyList()
        } else {
            try {
                val manager = context.getSystemService(SubscriptionManager::class.java)
                manager?.activeSubscriptionInfoList.orEmpty().map { info ->
                    val slot = info.simSlotIndex.takeIf { it >= 0 }?.plus(1) ?: 0
                    val name = info.displayName?.toString()?.takeIf { it.isNotBlank() } ?: info.carrierName?.toString()?.takeIf { it.isNotBlank() } ?: if (slot > 0) "SIM $slot" else "eSIM"
                    // The own number: the SMS role's READ_SMS lets the app read it (LOGIKA §2); none when the system doesn't know it
                    val number = try {
                        manager?.getPhoneNumber(info.subscriptionId)?.takeIf { it.isNotBlank() }
                    } catch (_: RuntimeException) {
                        null
                    }
                    Sim(info.subscriptionId, slot, name, number)
                }
            } catch (_: RuntimeException) {
                emptyList()
            }
        }
        val all = if (pretendSecond.value && real.size == 1) real + Sim(PRETEND_ID, 2, "Test SIM") else real
        remember(context, all)
        return SimChoice.ordered(all)
    }

    /** SIMs seen so far by subscription id ("slot|name"): a SIM taken out still has its name in the conversation's separators (SPEC-sim-and-composer §6). */
    private fun Context.seen() = getSharedPreferences("sims", Context.MODE_PRIVATE)

    private fun remember(context: Context, sims: List<Sim>) {
        val seen = context.seen()
        val changed = sims.filter { seen.getString(it.subId.toString(), null) != "${it.slot}|${it.name}" }
        if (changed.isNotEmpty()) seen.edit { changed.forEach { putString(it.subId.toString(), "${it.slot}|${it.name}") } }
    }

    /** A SIM seen before by its subscription id (its slot and last known name); null for one never seen. */
    fun seen(context: Context, subId: Int): Sim? = context.seen().getString(subId.toString(), null)?.let { value ->
        Sim(subId, value.substringBefore('|').toIntOrNull() ?: 0, value.substringAfter('|'))
    }

    /** The subscription a message really goes out on: the pretend SIM's messages go through the real one. */
    fun real(subId: Int): Int = if (subId == PRETEND_ID) SubscriptionManager.getDefaultSmsSubscriptionId() else subId

    /** The system's default SIM for SMS; null when there is none (it asks). */
    fun systemDefault(): Int? = if (pretendNoDefault) null else SubscriptionManager.getDefaultSmsSubscriptionId().takeIf(SubscriptionManager::isValidSubscriptionId)

    /** The SIMs, again whenever a SIM is put in, taken out, turned on or off, or renamed (and when the pretend one comes or goes). */
    fun changes(context: Context): Flow<List<Sim>> = callbackFlow {
        val manager = context.getSystemService(SubscriptionManager::class.java)
        val listener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() {
                trySend(Unit)
            }
        }
        trySend(Unit)
        manager?.addOnSubscriptionsChangedListener(context.mainExecutor, listener)
        awaitClose { manager?.removeOnSubscriptionsChangedListener(listener) }
    }.combine(pretendSecond) { _, _ -> active(context) }.distinctUntilChanged()
}
