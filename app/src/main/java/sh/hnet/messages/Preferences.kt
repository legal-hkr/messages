package sh.hnet.messages

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// A damaged file starts over with the defaults rather than taking the app (and an incoming message's notification) down on every start
private val Context.settings by preferencesDataStore("settings", corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() })

/**
 * Settings › Display (SPEC §5.17.3): the order names are shown in and the avatars' colors, with
 * Contacts' and Dialer's keys and defaults.
 *
 * @param lastFirst Names shown family name first ("Nowak, Anna")
 * @param avatarColors Letter avatars in many colors (Calendar's palette); false keeps the theme's three
 */
data class DisplaySettings(val lastFirst: Boolean = false, val avatarColors: Boolean = true)

/** Choices the user made in the UI that outlive the process (app-private, not backed up by the system). */
class Preferences(private val context: Context) {
    val display: Flow<DisplaySettings> = context.settings.data.catch { emit(emptyPreferences()) }.map {
        DisplaySettings(lastFirst = it[LAST_FIRST] ?: false, avatarColors = it[AVATAR_COLORS] ?: true)
    }.distinctUntilChanged()

    suspend fun setLastFirst(on: Boolean) = context.settings.edit { it[LAST_FIRST] = on }

    suspend fun setAvatarColors(many: Boolean) = context.settings.edit { it[AVATAR_COLORS] = many }

    /** Restore defaults (Settings › Reset): every setting of this store back to its default. */
    suspend fun restoreDefaults() = context.settings.edit { it.clear() }

    private companion object {
        val LAST_FIRST = booleanPreferencesKey("last_first")
        val AVATAR_COLORS = booleanPreferencesKey("avatar_colors")
    }
}
