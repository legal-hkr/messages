package sh.hnet.messages.backup

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.hnet.messages.DisplaySettings
import sh.hnet.messages.MmsSettings
import sh.hnet.messages.SendingSettings
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.BlockingRules
import sh.hnet.messages.model.GroupSend
import sh.hnet.messages.model.NumberRule
import sh.hnet.messages.model.RememberedSim

/**
 * Messages' backup file (LOGIKA §14 without the messages; owner, 3 Dec 2026: the messages come with 4b-2 in a later version), shaped as Dialer's and the rest of the family's: the settings, the blocking rules, the system's blocked numbers, how conversations are kept (pinned, archived, muted, in the Blocked folder, Not spam, their SIM) by their people rather than by thread – a thread id means nothing on another phone –, drafts and scheduled messages with their attachments in base64. Pure Kotlin, unit-tested.
 */
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val formatVersion: Int = FORMAT_VERSION,
    val appVersion: String,
    val appVersionCode: Long,
    /** ISO 8601, UTC. */
    val createdAt: String,
    val settings: BackupSettings = BackupSettings(),
    val rules: BackupRules = BackupRules(),
    /** The system's blocked numbers as they were entered, oldest first; null when the list couldn't be read (a restore then leaves it). */
    val blocked: List<String>? = null,
    val conversations: List<BackupConversation> = emptyList(),
    val drafts: List<BackupDraft> = emptyList(),
    val scheduled: List<BackupScheduled> = emptyList(),
) {
    companion object {
        const val FORMAT = "sh.hnet.messages.backup"
        const val FORMAT_VERSION = 1
    }
}

/** Every setting may be absent (a backup from before it existed): a restore then leaves the default. Choices by name in lower case ("archive", "best"). */
@Serializable
data class BackupSettings(
    /** "first_last" or "last_first". */
    val nameOrder: String? = null,
    /** "many" or "theme". */
    val avatarColors: String? = null,
    val swipeRight: String? = null,
    val swipeLeft: String? = null,
    val deliveryReports: Boolean? = null,
    val withoutPolish: Boolean? = null,
    val partCounter: Boolean? = null,
    val separateSms: Boolean? = null,
    val defaultSim: BackupSim? = null,
    val mmsAutoDownload: Boolean? = null,
    val mmsInRoaming: Boolean? = null,
    val pictureSize: String? = null,
    val voiceQuality: String? = null,
    val copyCode: Boolean? = null,
)

/** A SIM by its slot and name: another phone gives it another subscription id. */
@Serializable
data class BackupSim(val slot: Int, val name: String)

/** The blocking rules (LOGIKA §10): one action, into the Blocked folder. */
@Serializable
data class BackupRules(
    val unknown: Boolean? = null,
    val names: Boolean? = null,
    val shortCodes: Boolean? = null,
    /** Prefixes in E.164 with their "+" ("+4822800"). */
    val prefixes: List<String> = emptyList(),
    /** Countries by region code ("GB"). */
    val countries: List<String> = emptyList(),
    val words: List<String> = emptyList(),
    val removeOld: Boolean? = null,
)

/** How a conversation is kept, by its key – its people as the app compares them, sorted (`Conversations.key`), the same on every phone. */
@Serializable
data class BackupConversation(
    val key: String,
    val pinned: Boolean = false,
    val archivedAt: Long? = null,
    val mutedUntil: Long? = null,
    val caughtBy: String? = null,
    val caughtAt: Long? = null,
    val notSpam: Boolean = false,
    val sim: BackupSim? = null,
)

@Serializable
data class BackupDraft(
    val addresses: List<String>,
    val text: String = "",
    val subject: String? = null,
    val updatedAt: Long = 0,
    val attachments: List<BackupAttachment> = emptyList(),
)

@Serializable
data class BackupScheduled(
    val addresses: List<String>,
    /** "one", "group_mms" or "separate". */
    val mode: String,
    val text: String = "",
    val subject: String? = null,
    val at: Long,
    /** The SIM chosen for it, null for the conversation's own. */
    val sim: BackupSim? = null,
    val createdAt: Long = 0,
    val attachments: List<BackupAttachment> = emptyList(),
)

/** An attachment prepared for sending, its file in base64. */
@Serializable
data class BackupAttachment(
    /** "photo", "video", "audio", "contact" or "file". */
    val kind: String,
    val contentType: String,
    val name: String,
    val scaled: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val voice: Boolean = false,
    val data: String,
)

/** What a picked file turned out to be, before anything changes. */
sealed interface BackupCheck {
    data class Valid(val backup: BackupFile) : BackupCheck

    /** Not JSON, or JSON of something else. */
    data class NotOurs(val details: String) : BackupCheck

    /** Made by a later version with a format this one doesn't know. */
    data class Newer(val formatVersion: Int) : BackupCheck
}

object Backup {
    /** Lenient on what it reads (unknown fields from later versions within the format), plain on what it writes. */
    val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(backup: BackupFile): String = json.encodeToString(BackupFile.serializer(), backup)

    /** Checks [text] in order: JSON at all, our format, a version we read, then the content. */
    fun check(text: String): BackupCheck {
        val root = try {
            // A byte order mark from an editor the file was saved again in isn't JSON's
            json.parseToJsonElement(text.removePrefix("\uFEFF")).jsonObject
        } catch (e: SerializationException) {
            return BackupCheck.NotOurs(withoutInput(e.message) ?: "Not JSON")
        } catch (e: IllegalArgumentException) {
            return BackupCheck.NotOurs(withoutInput(e.message) ?: "Not a JSON object")
        }
        if (root.string("format") != BackupFile.FORMAT) return BackupCheck.NotOurs("format: ${root.string("format") ?: "absent"}")
        // Not a number (an object, a list) is as good as absent; jsonPrimitive would throw on it
        val version = (root["formatVersion"] as? JsonPrimitive)?.intOrNull ?: return BackupCheck.NotOurs("formatVersion absent")
        if (version < 1) return BackupCheck.NotOurs("formatVersion $version")
        if (version > BackupFile.FORMAT_VERSION) return BackupCheck.Newer(version)
        return try {
            BackupCheck.Valid(json.decodeFromJsonElement(BackupFile.serializer(), root))
        } catch (e: SerializationException) {
            BackupCheck.NotOurs(withoutInput(e.message) ?: "Malformed backup")
        } catch (e: IllegalArgumentException) {
            BackupCheck.NotOurs(withoutInput(e.message) ?: "Malformed backup")
        }
    }

    /** The backup's part of the settings. */
    fun settingsOf(display: DisplaySettings, sending: SendingSettings, mms: MmsSettings, copyCode: Boolean) = BackupSettings(
        nameOrder = if (display.lastFirst) ORDER_LAST_FIRST else ORDER_FIRST_LAST,
        avatarColors = if (display.avatarColors) COLORS_MANY else COLORS_THEME,
        swipeRight = name(display.swipeRight),
        swipeLeft = name(display.swipeLeft),
        deliveryReports = sending.deliveryReports,
        withoutPolish = sending.withoutPolish,
        partCounter = sending.partCounter,
        separateSms = sending.separateSms,
        defaultSim = sending.defaultSim?.let { BackupSim(it.slot, it.name) },
        mmsAutoDownload = mms.autoDownload,
        mmsInRoaming = mms.inRoaming,
        pictureSize = name(mms.pictureSize),
        voiceQuality = name(mms.voiceQuality),
        copyCode = copyCode,
    )

    fun rulesOf(rules: BlockingRules) = BackupRules(
        unknown = rules.unknown,
        names = rules.names,
        shortCodes = rules.shortCodes,
        prefixes = rules.numbers.filterIsInstance<NumberRule.Prefix>().map { it.prefix },
        countries = rules.numbers.filterIsInstance<NumberRule.Country>().map { it.region },
        words = rules.words,
        removeOld = rules.removeOld,
    )

    /** The settings a backup brings; what it leaves out, or a choice this version doesn't know, is the default. */
    fun display(s: BackupSettings): DisplaySettings {
        val defaults = DisplaySettings()
        return DisplaySettings(
            lastFirst = s.nameOrder?.let { it == ORDER_LAST_FIRST } ?: defaults.lastFirst,
            avatarColors = s.avatarColors?.let { it != COLORS_THEME } ?: defaults.avatarColors,
            swipeRight = choice(s.swipeRight, defaults.swipeRight),
            swipeLeft = choice(s.swipeLeft, defaults.swipeLeft),
        )
    }

    /** The default SIM comes as one found again by slot and name (no subscription id matches on another phone). */
    fun sending(s: BackupSettings): SendingSettings {
        val defaults = SendingSettings()
        return SendingSettings(
            deliveryReports = s.deliveryReports ?: defaults.deliveryReports,
            withoutPolish = s.withoutPolish ?: defaults.withoutPolish,
            partCounter = s.partCounter ?: defaults.partCounter,
            defaultSim = s.defaultSim?.let(::sim),
            separateSms = s.separateSms ?: defaults.separateSms,
        )
    }

    fun mms(s: BackupSettings): MmsSettings {
        val defaults = MmsSettings()
        return MmsSettings(
            autoDownload = s.mmsAutoDownload ?: defaults.autoDownload,
            inRoaming = s.mmsInRoaming ?: defaults.inRoaming,
            pictureSize = choice(s.pictureSize, defaults.pictureSize),
            voiceQuality = choice(s.voiceQuality, defaults.voiceQuality),
        )
    }

    /**
     * The rules a backup brings: a prefix or country that can't be read is left out, as is a repeat of one; words without line breaks or control characters, up to [MAX_WORD] characters, each once whatever its letter case.
     */
    fun blockingRules(r: BackupRules): BlockingRules {
        val defaults = BlockingRules()
        val numbers = (r.prefixes.filter { PREFIX.matches(it) }.map { NumberRule.Prefix(it) } + r.countries.filter { REGION.matches(it) }.map { NumberRule.Country(it) }).distinct()
        val words = r.words.map { it.trim() }.filter { word -> word.length in 1..MAX_WORD && word.none { it.isISOControl() } }.distinctBy { it.lowercase(Locale.ROOT) }
        return BlockingRules(
            unknown = r.unknown ?: defaults.unknown,
            names = r.names ?: defaults.names,
            shortCodes = r.shortCodes ?: defaults.shortCodes,
            numbers = numbers,
            words = words,
            removeOld = r.removeOld ?: defaults.removeOld,
        )
    }

    /** The blocked numbers a backup brings, in its order: every entry the system's list may hold (numbers, sender names), up to [MAX_ADDRESS] characters, no control characters. */
    fun blockedNumbers(list: List<String>): List<String> = list.map { it.trim() }.filter(::plainAddress).distinct()

    /** A conversation key or an address list fit to keep: not empty, not too long, nothing that would break a key or a stored line. */
    fun plainKey(key: String): Boolean = key.isNotBlank() && key.length <= MAX_KEY && key.none { it.isISOControl() }

    fun plainAddresses(addresses: List<String>): Boolean = addresses.isNotEmpty() && addresses.size <= MAX_PEOPLE && addresses.all(::plainAddress)

    private fun plainAddress(address: String): Boolean = address.trim().length in 1..MAX_ADDRESS && address.none { it.isISOControl() }

    fun sim(s: BackupSim): RememberedSim? = s.takeIf { it.slot > 0 && it.name.isNotBlank() }?.let { RememberedSim(NO_SUBSCRIPTION, it.slot, it.name) }

    /** A scheduled message's way, or null when this version doesn't know it. */
    fun mode(text: String): GroupSend? = GroupSend.entries.firstOrNull { name(it) == text }

    fun name(mode: GroupSend): String = mode.name.lowercase(Locale.ROOT)

    fun kind(text: String): AttachmentKind? = AttachmentKind.entries.firstOrNull { it.name.lowercase(Locale.ROOT) == text }

    fun name(kind: AttachmentKind): String = kind.name.lowercase(Locale.ROOT)

    private fun name(choice: Enum<*>): String = choice.name.lowercase(Locale.ROOT)

    private inline fun <reified T : Enum<T>> choice(text: String?, default: T): T = enumValues<T>().firstOrNull { it.name.lowercase(Locale.ROOT) == text } ?: default

    /** A parser's message without what it quotes of the file (its "JSON input: …", a quoted literal with digits): the details are shown and copied, and the file holds numbers and texts; key names and the parser's hints stay. */
    private fun withoutInput(message: String?): String? = message?.substringBefore("JSON input:")?.replace(QUOTED, "'…'")?.trim()?.ifEmpty { null }

    private val QUOTED = Regex("'[^']*[0-9][^']*'")

    private fun JsonObject.string(key: String): String? = try {
        this[key]?.jsonPrimitive?.contentOrNull
    } catch (_: IllegalArgumentException) {
        null
    }

    /** A remembered SIM's id that no subscription has: it is found by slot and name. */
    const val NO_SUBSCRIPTION = -1

    private const val ORDER_FIRST_LAST = "first_last"
    private const val ORDER_LAST_FIRST = "last_first"
    private const val COLORS_MANY = "many"
    private const val COLORS_THEME = "theme"
    private const val MAX_ADDRESS = 64
    private const val MAX_WORD = 100
    private const val MAX_PEOPLE = 100
    private const val MAX_KEY = MAX_ADDRESS * MAX_PEOPLE

    /** A prefix as the rules keep it: E.164's "+", a calling code that doesn't start with 0, at most 15 digits. */
    private val PREFIX = Regex("\\+[1-9][0-9]{0,14}")
    private val REGION = Regex("[A-Z]{2}")
}
