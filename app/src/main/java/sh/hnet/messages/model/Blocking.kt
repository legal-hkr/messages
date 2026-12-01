package sh.hnet.messages.model

import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.util.Locale

/** A rule over numbers on the Prefixes and countries page (SPEC §5.11, Dialer's form): one action here – into the Blocked folder. */
sealed interface NumberRule {
    /** A prefix as "+" and digits ("+4822800"), the way it is matched against a number in E.164. */
    data class Prefix(val prefix: String) : NumberRule

    /** A country by its region code ("GB"). */
    data class Country(val region: String) : NumberRule
}

/**
 * Messages' own blocking rules (SPEC §5.11, LOGIKA §10; the app's own, not Dialer's call rules): all off by default. What they catch goes into the Blocked folder, without a notification.
 *
 * @param unknown Numbers not in the contacts
 * @param names Sender names ("mBank")
 * @param shortCodes Short codes ("8080")
 * @param numbers Prefixes and countries, in the order they were added
 * @param words Words and phrases, in the order they were added
 * @param removeOld Messages in the folder older than 30 days are removed (on by default)
 */
data class BlockingRules(
    val unknown: Boolean = false,
    val names: Boolean = false,
    val shortCodes: Boolean = false,
    val numbers: List<NumberRule> = emptyList(),
    val words: List<String> = emptyList(),
    val removeOld: Boolean = true,
) {
    /** Whether any rule can catch a message. */
    val active: Boolean get() = unknown || names || shortCodes || numbers.isNotEmpty() || words.isNotEmpty()

    companion object {
        private const val LINE = '\n'

        /** The number rules as one stored text: "P +4822800", "C GB", a line each. */
        fun encodeNumbers(rules: List<NumberRule>): String = rules.joinToString(LINE.toString()) {
            when (it) {
                is NumberRule.Prefix -> "P ${it.prefix}"
                is NumberRule.Country -> "C ${it.region}"
            }
        }

        /** The stored text back; a line that can't be read is left out. */
        fun decodeNumbers(text: String?): List<NumberRule> = text.orEmpty().split(LINE).mapNotNull { line ->
            val parts = line.split(' ')
            if (parts.size != 2) return@mapNotNull null
            when (parts[0]) {
                "P" -> parts[1].takeIf { it.length > 1 && it[0] == '+' && it.drop(1).all(Char::isDigit) }?.let { NumberRule.Prefix(it) }
                "C" -> parts[1].takeIf { it.length == 2 && it.all(Char::isLetter) }?.let { NumberRule.Country(it.uppercase(Locale.ROOT)) }
                else -> null
            }
        }.distinct()

        /** The words as one stored text, a line each. */
        fun encodeWords(words: List<String>): String = words.joinToString(LINE.toString())

        fun decodeWords(text: String?): List<String> = text.orEmpty().split(LINE).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}

/** Which rule caught a conversation (shown in the Blocked folder and on its card), kept with the conversation's flags. */
sealed interface RuleReason {
    data object Unknown : RuleReason
    data object Name : RuleReason
    data object ShortCode : RuleReason
    data class Prefix(val prefix: String) : RuleReason
    data class Country(val region: String) : RuleReason
    data class Word(val word: String) : RuleReason

    /** As stored: "unknown", "name", "short", "p:+44", "c:GB", "w:win". */
    fun encode(): String = when (this) {
        Unknown -> "unknown"
        Name -> "name"
        ShortCode -> "short"
        is Prefix -> "p:$prefix"
        is Country -> "c:$region"
        is Word -> "w:$word"
    }

    companion object {
        /** The stored text back; anything else (a later version's kind) as Unknown, so a caught conversation stays caught. */
        fun decode(text: String): RuleReason = when {
            text == "name" -> Name
            text == "short" -> ShortCode
            text.startsWith("p:") -> Prefix(text.drop(2))
            text.startsWith("c:") && text.length == 4 && text.drop(2).all { it in 'A'..'Z' } -> Country(text.drop(2))
            text.startsWith("w:") -> Word(text.drop(2))
            else -> Unknown
        }
    }
}

/**
 * A received message as the rules see it.
 *
 * @param kind The sender's address kind
 * @param international The sender's number in E.164 ("+48221234567"), for prefixes; null when it can't be read
 * @param country The number's country ("PL"); null when it can't be told
 * @param contact Whether the sender is in the contacts
 * @param contactsKnown Whether the contacts could be read: without them no rule applies to a number or short code, so a contact is never caught (Dialer's)
 * @param emergency An emergency number
 * @param written The user has written to this conversation (a sent message in it)
 * @param notSpam The user said "Not spam" for this conversation
 * @param text The message's text, for the words
 */
data class IncomingSender(
    val kind: AddressKind,
    val international: String? = null,
    val country: String? = null,
    val contact: Boolean = false,
    val contactsKnown: Boolean = true,
    val emergency: Boolean = false,
    val written: Boolean = false,
    val notSpam: Boolean = false,
    val text: String = "",
)

/** The rules applied to a received message (SPEC §5.11, LOGIKA §10); pure, tested on the JVM. */
object Screening {
    /** The rule that catches the message, or null. The most exact rule is the reason: a prefix (the longest), a country, the sender's kind, a word. */
    fun decide(rules: BlockingRules, sender: IncomingSender): RuleReason? {
        if (!rules.active || sender.emergency || sender.contact || sender.written || sender.notSpam) return null
        // A number or short code could be a contact's: without the contacts nothing is told apart
        if (sender.kind != AddressKind.NAME && !sender.contactsKnown) return null
        when (sender.kind) {
            AddressKind.NUMBER -> {
                rules.numbers.filterIsInstance<NumberRule.Prefix>().filter { sender.international?.startsWith(it.prefix) == true }.maxByOrNull { it.prefix.length }?.let { return RuleReason.Prefix(it.prefix) }
                rules.numbers.filterIsInstance<NumberRule.Country>().firstOrNull { sender.country.equals(it.region, ignoreCase = true) }?.let { return RuleReason.Country(it.region) }
                if (rules.unknown) return RuleReason.Unknown
            }
            AddressKind.NAME -> if (rules.names) return RuleReason.Name
            AddressKind.SHORT_CODE -> if (rules.shortCodes) return RuleReason.ShortCode
            else -> {}
        }
        return rules.words.firstOrNull { Words.contains(sender.text, it) }?.let { RuleReason.Word(it) }
    }
}

/** Words matched as SPEC §5.11 says: case and diacritics aside (the family's folding), whole words – "win" catches "WIN!" and "wiń", not "window"; a phrase across any spaces or line breaks; a rule's edge that is no letter or digit ("100%", ".pl") needs no boundary there (review). */
object Words {
    fun contains(text: String, word: String): Boolean {
        val w = fold(word.trim())
        if (w.isEmpty()) return false
        val t = fold(text)
        val edgeStart = w.first().isLetterOrDigit()
        val edgeEnd = w.last().isLetterOrDigit()
        var from = 0
        while (true) {
            val at = t.indexOf(w, from)
            if (at < 0) return false
            val before = !edgeStart || at == 0 || !t[at - 1].isLetterOrDigit()
            val end = at + w.length
            val after = !edgeEnd || end == t.length || !t[end].isLetterOrDigit()
            if (before && after) return true
            from = at + 1
        }
    }

    /** Folded, every run of white space one space. */
    private fun fold(text: String): String = buildString(text.length) {
        var space = false
        text.forEach { c ->
            if (c.isWhitespace()) {
                if (!space) append(' ')
                space = true
            } else {
                append(Search.fold(c))
                space = false
            }
        }
    }
}

/** Prefixes as the user types them (Dialer's `RulePrefixes`, kept in step): read into "+" and digits, and shown grouped. */
object RulePrefixes {
    private val util: PhoneNumberUtil by lazy { PhoneNumberUtil.getInstance() }

    /**
     * [text] as a prefix to match: with "+" (or the international prefix, "00", "011" in North America) international; without it national in [home] ("22 800" in Poland is "+48 22 800"), its trunk prefix dropped ("030" in Germany is "+49 30"). Null when it is no prefix: letters, no digits, a calling code no country has, or only a trunk prefix.
     */
    fun parse(text: String, home: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.any { !it.isDigit() && it !in SEPARATORS }) return null
        if (trimmed.drop(1).contains('+')) return null
        val digits = trimmed.filter(Char::isDigit)
        if (digits.isEmpty()) return null
        val region = home.uppercase(Locale.ROOT)
        val code = util.getCountryCodeForRegion(region)
        val idd = if (code == 1) "011" else "00"
        val international = when {
            trimmed.startsWith("+") -> digits
            digits.startsWith(idd) && digits.length > idd.length -> digits.drop(idd.length)
            else -> {
                if (code <= 0) return null
                val national = withoutTrunk(digits, region) ?: return null
                "$code$national"
            }
        }
        val calling = callingCode(international) ?: return null
        val rest = international.drop(calling.toString().length)
        val country = util.getRegionCodeForCountryCode(calling)
        val national = if (rest.isEmpty()) rest else withoutTrunk(rest, country, afterCode = true) ?: return null
        return "+$calling$national"
    }

    private fun withoutTrunk(digits: String, region: String, afterCode: Boolean = false): String? {
        val trunk = util.getNddPrefixForRegion(region, true)?.takeIf { it.isNotEmpty() } ?: return digits
        if (!digits.startsWith(trunk) || (afterCode && trunk != "0")) return digits
        return digits.drop(trunk.length).ifEmpty { null }
    }

    private fun callingCode(digits: String): Int? = if (digits.startsWith('0')) null else (1..minOf(3, digits.length)).map { digits.take(it).toInt() }.firstOrNull { util.getRegionCodeForCountryCode(it) != UNKNOWN }

    /** "+4822800" grouped as its country writes numbers: "+48 22 800". */
    fun format(prefix: String): String {
        val region = callingCode(prefix.removePrefix("+"))?.let { util.getRegionCodeForCountryCode(it) }?.takeIf { it != NON_GEOGRAPHIC } ?: "US"
        val formatter = util.getAsYouTypeFormatter(region)
        var out = prefix
        prefix.forEach { out = formatter.inputDigit(it) }
        return out.trim()
    }

    private const val SEPARATORS = " -().+/"
    private const val UNKNOWN = "ZZ"
    private const val NON_GEOGRAPHIC = "001"
}
