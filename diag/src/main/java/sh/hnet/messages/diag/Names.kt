package sh.hnet.messages.diag

/** Pure helpers for the report: flag sets and values turned into names, carrier configuration keys read by their type suffix. */
object Names {

    /** The names of the bits set in [value]; bits without a name come out as hex, so nothing the platform adds later is lost. */
    fun flags(value: Int, table: List<Pair<Int, String>>): List<String> {
        var rest = value
        val names = buildList {
            for ((bit, name) in table) {
                if (bit != 0 && value and bit == bit) {
                    add(name)
                    rest = rest and bit.inv()
                }
            }
        }
        return if (rest == 0) names else names + ("0x" + rest.toString(16))
    }

    /** The name of one value from [table], else the number itself. */
    fun value(value: Int, table: List<Pair<Int, String>>): String = table.firstOrNull { it.first == value }?.second ?: value.toString()

    /** How a carrier configuration value is stored, from its key's suffix (CarrierConfigManager names every key by its type). */
    enum class ConfigKind { BOOL, INT, LONG, DOUBLE, STRING, STRING_ARRAY, INT_ARRAY, LONG_ARRAY, BOOL_ARRAY, BUNDLE, UNKNOWN }

    fun configKind(key: String): ConfigKind = when {
        key.endsWith("_string_array") || key.endsWith("_strings") -> ConfigKind.STRING_ARRAY
        key.endsWith("_int_array") -> ConfigKind.INT_ARRAY
        key.endsWith("_long_array") -> ConfigKind.LONG_ARRAY
        key.endsWith("_bool_array") || key.endsWith("_boolean_array") -> ConfigKind.BOOL_ARRAY
        key.endsWith("_bool") || key.endsWith("_boolean") -> ConfigKind.BOOL
        key.endsWith("_int") -> ConfigKind.INT
        key.endsWith("_long") -> ConfigKind.LONG
        key.endsWith("_double") -> ConfigKind.DOUBLE
        key.endsWith("_string") -> ConfigKind.STRING
        key.endsWith("_bundle") -> ConfigKind.BUNDLE
        else -> ConfigKind.UNKNOWN
    }

    /** A count per name, sorted by the count, for the report's histograms. */
    fun histogram(counts: Map<String, Int>): List<Pair<String, Int>> = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key to it.value }

    /**
     * What kind of address a message has, without keeping the address: an e-mail, a sender name (alphanumeric, as banks and shops send), a short code
     * (up to six digits, as carriers' services use), an international or a national number, or MMS's placeholder for the phone's own number.
     */
    fun addressKind(address: String?): String {
        val a = address?.trim().orEmpty()
        return when {
            a.isEmpty() -> "empty"
            a == "insert-address-token" -> "selfToken"
            '@' in a -> "email"
            a.any { it.isLetter() } -> "alphanumeric"
            a.startsWith("+") || a.startsWith("00") -> "international"
            a.count { it.isDigit() } in 1..6 -> "shortCode"
            else -> "national"
        }
    }

    /** Recipient counts in a few buckets: one person, two, small and large groups. */
    fun bucket(count: Int): String = when {
        count <= 0 -> "0"
        count == 1 -> "1"
        count == 2 -> "2"
        count <= 5 -> "3-5"
        count <= 10 -> "6-10"
        else -> "11+"
    }

    data class Stats(val count: Int, val median: Long, val p90: Long, val max: Long)

    /** Count, median, 90th percentile (nearest rank) and maximum; null for no values. */
    fun stats(values: List<Long>): Stats? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        fun rank(p: Int) = sorted[((sorted.size * p + 99) / 100 - 1).coerceIn(0, sorted.lastIndex)]
        return Stats(sorted.size, rank(50), rank(90), sorted.last())
    }

    /** Whether a carrier configuration key is about messaging, by its constant's name (KEY_MMS_…, KEY_SMS_…) or its value ("imssms.…", "enableSMSDeliveryReports"). */
    fun isMessagingKey(name: String): Boolean = name.contains("mms", ignoreCase = true) || name.contains("sms", ignoreCase = true)

    private const val POLISH = "ąćęłńóśźżĄĆĘŁŃÓŚŹŻ"
    private const val POLISH_PLAIN = "acelnoszzACELNOSZZ"

    fun hasPolishLetters(text: String): Boolean = text.any { it in POLISH }

    /** The text with only the Polish letters replaced by their plain ones, as an option to drop them would send it; every other character stays. */
    fun withoutPolishLetters(text: String): String = buildString(text.length) { text.forEach { c -> append(POLISH.indexOf(c).let { if (it < 0) c else POLISH_PLAIN[it] }) } }
}
