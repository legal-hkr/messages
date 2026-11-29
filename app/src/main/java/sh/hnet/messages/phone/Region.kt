package sh.hnet.messages.phone

import android.content.Context
import android.util.LruCache
import android.os.SystemClock
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.PhoneNumbers

/** The phone's country for numbers written without one (as Contacts and Dialer): the network's, else the SIM's, else the app's language's. */
object Region {
    /** The country read last and when (elapsed time): every list row asks, and asking the system is a call to another process. */
    @Volatile
    private var cached: Pair<String, Long>? = null

    /** Formatted addresses by address and country: formatting parses the number. */
    private val formatted = LruCache<String, String>(2048)

    /** The country, read again at most once a minute (it changes only when the phone moves to another country's network). */
    fun of(context: Context): String {
        val now = SystemClock.elapsedRealtime()
        cached?.let { (country, at) -> if (now - at < MAX_AGE_MS) return country }
        return read(context).also { cached = it to now }
    }

    private fun read(context: Context): String {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val country = try {
            telephony?.networkCountryIso?.takeIf { it.isNotEmpty() } ?: telephony?.simCountryIso.orEmpty()
        } catch (_: UnsupportedOperationException) {
            // A device without telephony
            ""
        }
        return country.ifEmpty { Locale.getDefault().country }.uppercase(Locale.ROOT)
    }

    /** An address as the app shows it: a number grouped the way its country writes it (as Contacts), anything else as it came. */
    fun display(context: Context, address: String): String {
        if (Addresses.kind(address) != AddressKind.NUMBER) return address.trim()
        val region = of(context)
        val key = "$region|$address"
        formatted.get(key)?.let { return it }
        return (PhoneNumberUtils.formatNumber(address, PhoneNumbers.regionOf(address, region)) ?: address).also { formatted.put(key, it) }
    }

    private const val MAX_AGE_MS = 60_000L
}
