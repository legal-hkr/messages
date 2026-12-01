package sh.hnet.messages.model

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.ShortNumberInfo
import com.google.i18n.phonenumbers.geocoding.PhoneNumberOfflineGeocoder
import java.util.Locale

/**
 * Reading numbers offline with libphonenumber, copied from Dialer (model/PhoneNumbers.kt) as far as
 * Messages needs it so far, and kept in step with it. No Android, so tested on the JVM.
 */
object PhoneNumbers {

    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }
    private val geocoder: PhoneNumberOfflineGeocoder by lazy { PhoneNumberOfflineGeocoder.getInstance() }
    private val shortNumbers: ShortNumberInfo by lazy { ShortNumberInfo.getInstance() }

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

    /**
     * Whether a typed [number] can be written to (SPEC §5.5: "Send to …", else "Enter the full number"): a valid number, a short code the country knows (8080), or one of a possible length at least as long as the country's mobile numbers – a number the library's ranges don't know yet isn't refused. Too short, or a country code that doesn't exist: not yet.
     */
    fun isComplete(number: String, region: String): Boolean {
        val home = regionOf(number, region).uppercase(Locale.ROOT)
        val parsed = try {
            util.parse(number, home)
        } catch (_: NumberParseException) {
            return false
        }
        if (util.isValidNumber(parsed) || shortNumbers.isValidShortNumberForRegion(parsed, home)) return true
        if (util.isPossibleNumberWithReason(parsed) != PhoneNumberUtil.ValidationResult.IS_POSSIBLE) return false
        // Possible lengths are wide (Poland's 6 to 9 digits): as long as the country's mobile numbers, or it is still being typed
        val country = util.getRegionCodeForCountryCode(parsed.countryCode)
        val example = util.getExampleNumberForType(country, PhoneNumberUtil.PhoneNumberType.MOBILE) ?: util.getExampleNumber(country)
        val needed = example?.let { util.getNationalSignificantNumber(it).length } ?: return true
        return util.getNationalSignificantNumber(parsed).length >= needed
    }

    /** [number] as E.164 ("+48601234567") when it is valid where it is read ([regionOf]), so one number in two notations is one; null otherwise. */
    fun e164(number: String, region: String): String? = try {
        util.parse(number, regionOf(number, region).uppercase(Locale.ROOT)).takeIf { util.isValidNumber(it) }?.let { util.format(it, PhoneNumberUtil.PhoneNumberFormat.E164) }
    } catch (_: NumberParseException) {
        null
    }

    /** The country of [number] as a region code ("PL"), read where the app reads it ([regionOf]); null when it can't be told. */
    fun regionCode(number: String, region: String): String? {
        val parsed = try {
            util.parse(number, regionOf(number, region).uppercase(Locale.ROOT))
        } catch (_: NumberParseException) {
            return null
        }
        if (!util.isValidNumber(parsed)) return null
        return util.getRegionCodeForNumber(parsed)?.takeIf { it != UNKNOWN_REGION && it != "001" }
    }

    /** The country of "+" and digits by its calling code alone, its main country ("+44…" is GB; "+1…" none – many countries share it); for numbers the library can't validate. */
    fun regionOfInternational(international: String): String? {
        val digits = international.removePrefix("+")
        if (digits.startsWith('0')) return null
        val code = (1..minOf(3, digits.length)).map { digits.take(it).toInt() }.firstOrNull { util.getRegionCodeForCountryCode(it) != UNKNOWN_REGION } ?: return null
        if (code == 1) return null
        return util.getRegionCodeForCountryCode(code).takeIf { it != UNKNOWN_REGION && it != "001" }
    }

    /** A country of a list: its region code ("PL"), calling code (48), name in the app's language and flag (Dialer's and Contacts' `Country`, kept in step). */
    data class Country(val region: String, val code: Int, val name: String, val flag: String)

    /** Every country with a calling code, by name in [locale]'s order; worked out once per language. */
    fun countries(locale: Locale): List<Country> = synchronized(listed) {
        listed.getOrPut(locale) {
            val collator = java.text.Collator.getInstance(locale)
            util.supportedRegions.map { country(it, locale) }.sortedWith(compareBy(collator) { it.name })
        }
    }

    private val listed = HashMap<Locale, List<Country>>()

    fun country(region: String, locale: Locale): Country =
        Country(region, util.getCountryCodeForRegion(region), Locale.Builder().setRegion(region).build().getDisplayCountry(locale).ifEmpty { region }, flag(region))

    /** The flag as the system draws it: the two regional indicator symbols of the region code. */
    fun flag(region: String): String = region.uppercase(Locale.ROOT).map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

    /** The country code of [region] ("48" for PL), for matching numbers typed without it; null for an unknown region. */
    fun countryCode(region: String): String? = util.getCountryCodeForRegion(region.uppercase(Locale.ROOT)).takeIf { it > 0 }?.toString()

    /** The national (trunk) prefix numbers of [region] are dialed with inside the country ("0" in the UK and Germany); null where there is none (Poland). */
    fun trunkPrefix(region: String): String? = util.getNddPrefixForRegion(region.uppercase(Locale.ROOT), true)?.takeIf { it.isNotEmpty() }

    /** libphonenumber's "unknown region": every number is foreign to it, so the geocoder names the number's country. */
    private const val UNKNOWN_REGION = "ZZ"
}
