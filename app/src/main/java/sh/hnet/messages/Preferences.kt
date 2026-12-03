package sh.hnet.messages

import sh.hnet.messages.model.BlockingRules
import sh.hnet.messages.model.NumberRule
import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import sh.hnet.messages.model.PictureSize
import sh.hnet.messages.model.RememberedSim
import sh.hnet.messages.model.SwipeAction
import sh.hnet.messages.model.VoiceQuality

// A damaged file starts over with the defaults rather than taking the app (and an incoming message's notification) down on every start
private val Context.settings by preferencesDataStore("settings", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/**
 * Settings › Display (SPEC §5.17.3): the order names are shown in and the avatars' colors, with
 * Contacts' and Dialer's keys and defaults.
 *
 * @param lastFirst Names shown family name first ("Nowak, Anna")
 * @param avatarColors Letter avatars in many colors (Calendar's palette); false keeps the theme's three
 */
data class DisplaySettings(val lastFirst: Boolean = false, val avatarColors: Boolean = true, val swipeRight: SwipeAction = SwipeAction.ARCHIVE, val swipeLeft: SwipeAction = SwipeAction.DELETE)

/**
 * Settings › Sending (SPEC §5.17.1).
 *
 * @param deliveryReports Ask for SMS delivery reports (where the carrier gives them)
 * @param withoutPolish Send the Polish letters as plain ones (W7, off by default)
 * @param partCounter The ring around Send with the parts (the owner, 30 Nov 2026: off by default – SMS are unlimited in nearly every plan)
 * @param defaultSim The SIM new conversations send with (two SIMs; SPEC §5.17.1); null: the system's default
 * @param separateSms A new conversation with several people sends each their own message (SPEC §5.6; off: one group MMS, W8)
 */
data class SendingSettings(val deliveryReports: Boolean = true, val withoutPolish: Boolean = false, val partCounter: Boolean = false, val defaultSim: RememberedSim? = null, val separateSms: Boolean = false)

/**
 * Settings › MMS (SPEC §5.17.2).
 *
 * @param autoDownload MMS are downloaded as they come (on); off, each waits for its Download
 * @param inRoaming Also while roaming (off: data abroad can cost more)
 * @param pictureSize How large sent pictures are made (owner, 1 Dec 2026: the best by default)
 * @param voiceQuality How voice notes are recorded (owner, 1 Dec 2026: better quality by default, or better compatibility)
 */
data class MmsSettings(val autoDownload: Boolean = true, val inRoaming: Boolean = false, val pictureSize: PictureSize = PictureSize.BEST, val voiceQuality: VoiceQuality = VoiceQuality.QUALITY)

/** Choices the user made in the UI that outlive the process (app-private, not backed up by the system). */
class Preferences(private val context: Context) {
    val display: Flow<DisplaySettings> = context.settings.data.catch { emit(emptyPreferences()) }.map {
        DisplaySettings(
            lastFirst = it[LAST_FIRST] ?: false,
            avatarColors = it[AVATAR_COLORS] ?: true,
            swipeRight = it[SWIPE_RIGHT]?.let { name -> SwipeAction.entries.firstOrNull { action -> action.name == name } } ?: SwipeAction.ARCHIVE,
            swipeLeft = it[SWIPE_LEFT]?.let { name -> SwipeAction.entries.firstOrNull { action -> action.name == name } } ?: SwipeAction.DELETE,
        )
    }.distinctUntilChanged()

    val sending: Flow<SendingSettings> = context.settings.data.catch { emit(emptyPreferences()) }.map {
        val sim = it[DEFAULT_SIM_ID]?.let { id -> RememberedSim(id, it[DEFAULT_SIM_SLOT] ?: 0, it[DEFAULT_SIM_NAME].orEmpty()) }
        SendingSettings(deliveryReports = it[DELIVERY_REPORTS] ?: true, withoutPolish = it[WITHOUT_POLISH] ?: false, partCounter = it[PART_COUNTER] ?: false, defaultSim = sim, separateSms = it[SEPARATE_SMS] ?: false)
    }.distinctUntilChanged()

    val mms: Flow<MmsSettings> = context.settings.data.catch { emit(emptyPreferences()) }.map {
        MmsSettings(
            autoDownload = it[MMS_AUTO] ?: true,
            inRoaming = it[MMS_ROAMING] ?: false,
            pictureSize = it[MMS_PICTURE_SIZE]?.let { name -> PictureSize.entries.firstOrNull { size -> size.name == name } } ?: PictureSize.BEST,
            voiceQuality = it[MMS_VOICE_QUALITY]?.let { name -> VoiceQuality.entries.firstOrNull { quality -> quality.name == name } } ?: VoiceQuality.QUALITY,
        )
    }.distinctUntilChanged()

    /** The blocking rules (SPEC §5.11), all off by default; removing old caught messages on. */
    val blocking: Flow<BlockingRules> = context.settings.data.catch { emit(emptyPreferences()) }.map {
        BlockingRules(it[BLOCK_UNKNOWN] ?: false, it[BLOCK_NAMES] ?: false, it[BLOCK_SHORT_CODES] ?: false, BlockingRules.decodeNumbers(it[BLOCK_NUMBERS]), BlockingRules.decodeWords(it[BLOCK_WORDS]), it[BLOCK_REMOVE_OLD] ?: true)
    }

    suspend fun setBlockUnknown(on: Boolean) = context.settings.edit { it[BLOCK_UNKNOWN] = on }

    suspend fun setBlockNames(on: Boolean) = context.settings.edit { it[BLOCK_NAMES] = on }

    suspend fun setBlockShortCodes(on: Boolean) = context.settings.edit { it[BLOCK_SHORT_CODES] = on }

    suspend fun setBlockRemoveOld(on: Boolean) = context.settings.edit { it[BLOCK_REMOVE_OLD] = on }

    /** [rule] added at the end, or at [at] (an Undo putting it back); the same prefix or country isn't added twice. */
    suspend fun putNumberRule(rule: NumberRule, at: Int? = null) = context.settings.edit {
        val list = BlockingRules.decodeNumbers(it[BLOCK_NUMBERS]).filterNot { r -> r == rule }.toMutableList()
        if (at != null) list.add(at.coerceIn(0, list.size), rule) else list += rule
        it[BLOCK_NUMBERS] = BlockingRules.encodeNumbers(list)
    }

    /** Takes [rule] off; returns where it was (for Undo), null when it wasn't there. */
    suspend fun removeNumberRule(rule: NumberRule): Int? {
        var at: Int? = null
        context.settings.edit {
            val list = BlockingRules.decodeNumbers(it[BLOCK_NUMBERS])
            at = list.indexOf(rule).takeIf { i -> i >= 0 }
            it[BLOCK_NUMBERS] = BlockingRules.encodeNumbers(list - rule)
        }
        return at
    }

    /** [word] added at the end, or at [at]; the same word (letter case aside) isn't added twice. */
    suspend fun putWord(word: String, at: Int? = null) = context.settings.edit {
        val list = BlockingRules.decodeWords(it[BLOCK_WORDS]).filterNot { w -> w.equals(word, ignoreCase = true) }.toMutableList()
        if (at != null) list.add(at.coerceIn(0, list.size), word) else list += word
        it[BLOCK_WORDS] = BlockingRules.encodeWords(list)
    }

    suspend fun removeWord(word: String): Int? {
        var at: Int? = null
        context.settings.edit {
            val list = BlockingRules.decodeWords(it[BLOCK_WORDS])
            at = list.indexOf(word).takeIf { i -> i >= 0 }
            it[BLOCK_WORDS] = BlockingRules.encodeWords(list - word)
        }
        return at
    }

    /** Settings › Notifications › Copy code in notifications (SPEC §5.14), on by default. */
    val copyCode: Flow<Boolean> = context.settings.data.catch { emit(emptyPreferences()) }.map { it[COPY_CODE] ?: true }

    suspend fun setCopyCode(on: Boolean) = context.settings.edit { it[COPY_CODE] = on }

    suspend fun setMmsAutoDownload(on: Boolean) = context.settings.edit { it[MMS_AUTO] = on }

    suspend fun setMmsInRoaming(on: Boolean) = context.settings.edit { it[MMS_ROAMING] = on }

    suspend fun setMmsPictureSize(size: PictureSize) = context.settings.edit { it[MMS_PICTURE_SIZE] = size.name }

    suspend fun setMmsVoiceQuality(quality: VoiceQuality) = context.settings.edit { it[MMS_VOICE_QUALITY] = quality.name }

    suspend fun setDeliveryReports(on: Boolean) = context.settings.edit { it[DELIVERY_REPORTS] = on }

    suspend fun setWithoutPolish(on: Boolean) = context.settings.edit { it[WITHOUT_POLISH] = on }

    suspend fun setPartCounter(on: Boolean) = context.settings.edit { it[PART_COUNTER] = on }

    /** Settings › Sending › Messages to several people: separate SMS (true) or group MMS (false, the default – W8). */
    suspend fun setSeparateSms(on: Boolean) = context.settings.edit { it[SEPARATE_SMS] = on }

    /** Settings › Sending › Default SIM: [sim], or null for the system's default. */
    suspend fun setDefaultSim(sim: RememberedSim?) = context.settings.edit {
        if (sim == null) {
            it.remove(DEFAULT_SIM_ID)
            it.remove(DEFAULT_SIM_SLOT)
            it.remove(DEFAULT_SIM_NAME)
        } else {
            it[DEFAULT_SIM_ID] = sim.subId
            it[DEFAULT_SIM_SLOT] = sim.slot
            it[DEFAULT_SIM_NAME] = sim.name
        }
    }

    suspend fun setLastFirst(on: Boolean) = context.settings.edit { it[LAST_FIRST] = on }

    suspend fun setAvatarColors(many: Boolean) = context.settings.edit { it[AVATAR_COLORS] = many }

    /** Settings › Display › Swipe right or left (SPEC §5.17.3). */
    suspend fun setSwipe(right: Boolean, action: SwipeAction) = context.settings.edit { it[if (right) SWIPE_RIGHT else SWIPE_LEFT] = action.name }

    /** A backup's restore (LOGIKA §14): every setting of this store replaced with [display], [sending], [mms], [copyCode] and [rules] in one write – what the backup left out is the default. */
    suspend fun replace(display: DisplaySettings, sending: SendingSettings, mms: MmsSettings, copyCode: Boolean, rules: BlockingRules) = context.settings.edit {
        it.clear()
        it[LAST_FIRST] = display.lastFirst
        it[AVATAR_COLORS] = display.avatarColors
        it[SWIPE_RIGHT] = display.swipeRight.name
        it[SWIPE_LEFT] = display.swipeLeft.name
        it[DELIVERY_REPORTS] = sending.deliveryReports
        it[WITHOUT_POLISH] = sending.withoutPolish
        it[PART_COUNTER] = sending.partCounter
        it[SEPARATE_SMS] = sending.separateSms
        sending.defaultSim?.let { sim ->
            it[DEFAULT_SIM_ID] = sim.subId
            it[DEFAULT_SIM_SLOT] = sim.slot
            it[DEFAULT_SIM_NAME] = sim.name
        }
        it[MMS_AUTO] = mms.autoDownload
        it[MMS_ROAMING] = mms.inRoaming
        it[MMS_PICTURE_SIZE] = mms.pictureSize.name
        it[MMS_VOICE_QUALITY] = mms.voiceQuality.name
        it[COPY_CODE] = copyCode
        it[BLOCK_UNKNOWN] = rules.unknown
        it[BLOCK_NAMES] = rules.names
        it[BLOCK_SHORT_CODES] = rules.shortCodes
        it[BLOCK_NUMBERS] = BlockingRules.encodeNumbers(rules.numbers)
        it[BLOCK_WORDS] = BlockingRules.encodeWords(rules.words)
        it[BLOCK_REMOVE_OLD] = rules.removeOld
    }

    /** Restore defaults (Settings › Reset): every setting of this store back to its default. */
    suspend fun restoreDefaults() = context.settings.edit { it.clear() }

    private companion object {
        val LAST_FIRST = booleanPreferencesKey("last_first")
        val AVATAR_COLORS = booleanPreferencesKey("avatar_colors")
        val SWIPE_RIGHT = stringPreferencesKey("swipe_right")
        val SWIPE_LEFT = stringPreferencesKey("swipe_left")
        val DELIVERY_REPORTS = booleanPreferencesKey("delivery_reports")
        val WITHOUT_POLISH = booleanPreferencesKey("without_polish")
        val PART_COUNTER = booleanPreferencesKey("part_counter")
        val SEPARATE_SMS = booleanPreferencesKey("separate_sms")
        val MMS_AUTO = booleanPreferencesKey("mms_auto_download")
        val MMS_ROAMING = booleanPreferencesKey("mms_in_roaming")
        val MMS_PICTURE_SIZE = stringPreferencesKey("mms_picture_size")
        val MMS_VOICE_QUALITY = stringPreferencesKey("mms_voice_quality")
        val COPY_CODE = booleanPreferencesKey("copy_code")
        val BLOCK_UNKNOWN = booleanPreferencesKey("block_unknown")
        val BLOCK_NAMES = booleanPreferencesKey("block_names")
        val BLOCK_SHORT_CODES = booleanPreferencesKey("block_short_codes")
        val BLOCK_NUMBERS = stringPreferencesKey("block_numbers")
        val BLOCK_WORDS = stringPreferencesKey("block_words")
        val BLOCK_REMOVE_OLD = booleanPreferencesKey("block_remove_old")
        val DEFAULT_SIM_ID = intPreferencesKey("default_sim_id")
        val DEFAULT_SIM_SLOT = intPreferencesKey("default_sim_slot")
        val DEFAULT_SIM_NAME = stringPreferencesKey("default_sim_name")
    }
}
