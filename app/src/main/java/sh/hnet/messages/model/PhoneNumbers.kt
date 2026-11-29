package sh.hnet.messages.model

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.geocoding.PhoneNumberOfflineGeocoder
import java.util.Locale

/**
 * Reading numbers offline with libphonenumber, copied from Dialer (model/PhoneNumbers.kt) as far as
 * Messages needs it so far, and kept in step with it. No Android, so tested on the JVM.
 */
object PhoneNumbers {

    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }
    private val geocoder: PhoneNumberOfflineGeocoder by lazy { PhoneNumberOfflineGeocoder.getInstance() }

    /** The phone's own region setting (the first language's region: "PL"), set by the app at start and when the system's settings change. */
    @Volatile
    var homeRegion: String? = null

    /**
     * The country [number] is read in: [region] (the network's) when the number is valid there or carries
     * its own code; a number without a code valid only in [homeRegion] is read there; [region] otherwise.
     */
    fun regionOf(number: String, region: String): String {
        val home = homeRegion?.takeIf { it.length == 2 && !it.equals(region, ignoreCase = true) } ?: return region
        if (number.trimStart().startsWith("+") || isValidIn(number, region)) return region
        return if (isValidIn(number, home)) home.uppercase(Locale.ROOT) else region
    }

    private fun isValidIn(number: String, region: String): Boolean = try {
        util.isValidNumber(util.parse(number, region.uppercase(Locale.ROOT)))
    } catch (_: NumberParseException) {
        false
    }

    /** Whether [number] is from another country than [country] (the phone's): the conversation's top bar then names its country (SPEC §5.3.1). */
    fun isForeign(number: String, country: String): Boolean {
        val parsed = try {
            util.parse(number, regionOf(number, country).uppercase(Locale.ROOT))
        } catch (_: NumberParseException) {
            return false
        }
        if (!util.isValidNumber(parsed)) return false
        return !util.getRegionCodeForNumber(parsed).equals(country, ignoreCase = true)
    }

    /** The country of a valid [number] in the user's language ("Poland"), read from [country]; null when it can't be told. */
    // The geocoder fills its prefix maps on first use without a lock: one caller at a time
    @Synchronized
    fun countryName(number: String, country: String, locale: Locale): String? {
        val parsed = try {
            util.parse(number, regionOf(number, country).uppercase(Locale.ROOT))
        } catch (_: NumberParseException) {
            return null
        }
        if (!util.isValidNumber(parsed)) return null
        return geocoder.getDescriptionForNumber(parsed, locale, UNKNOWN_REGION).takeIf { it.isNotBlank() }
    }

    /** libphonenumber's "unknown region": every number is foreign to it, so the geocoder names the number's country. */
    private const val UNKNOWN_REGION = "ZZ"
}
