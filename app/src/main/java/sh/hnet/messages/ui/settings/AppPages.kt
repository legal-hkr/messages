@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.ui.components.ConfirmDestructiveDialog
import sh.hnet.messages.ui.components.DestructiveButton
import sh.hnet.messages.ui.components.SettingsDescription
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsGroupHeader
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.SettingsRadioRow

/** A language the app is translated into; an empty tag follows the system. */
class AppLanguage(val tag: String, @param:StringRes val name: Int)

val appLanguages = listOf(
    AppLanguage("", R.string.language_system_default),
    AppLanguage("en", R.string.language_name_en),
    AppLanguage("pl", R.string.language_name_pl),
)

/** The app's language tag; empty when it follows the system. */
fun currentLanguageTag(context: Context): String {
    val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
    return if (locales.isEmpty) "" else locales.get(0)?.language.orEmpty()
}

private fun setLanguage(context: Context, tag: String) {
    context.getSystemService(LocaleManager::class.java).applicationLocales =
        if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
}

/**
 * Language (as ComfyChair): one choice among the translations. The choice is held here, set by the tap and read again
 * at each change of configuration (the activity is recreated by a change of language), so the list never keeps the old
 * language marked.
 */
@Composable
fun LanguageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var current by remember(configuration) { mutableStateOf(currentLanguageTag(context)) }
    SettingsPage(title = stringResource(R.string.title_settings_language), onBack = onBack) {
        Column(Modifier.selectableGroup()) {
            SettingsGroup {
                appLanguages.forEach { language ->
                    row { shapes ->
                        SettingsRadioRow(shapes, stringResource(language.name), selected = language.tag == current, onSelect = {
                            if (language.tag != current) {
                                setLanguage(context, language.tag)
                                current = language.tag
                            }
                        })
                    }
                }
            }
        }
    }
}

/**
 * Reset: Restore defaults, confirmed (as ComfyChair). Settings go back to their defaults and the
 * language follows the system.
 */
@Composable
fun ResetScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val scope = rememberCoroutineScope()
    var confirming by rememberSaveable { mutableStateOf(false) }
    val done = stringResource(R.string.msg_defaults_restored)
    SettingsPage(title = stringResource(R.string.title_settings_reset), onBack = onBack) {
        SettingsGroupHeader(stringResource(R.string.title_settings))
        SettingsDescription(stringResource(R.string.desc_settings_reset))
        // A single destructive action: an outlined button in the error color (owner's decision)
        DestructiveButton(stringResource(R.string.button_restore_defaults), R.drawable.ic_history, { confirming = true }, Modifier.padding(top = 8.dp))
    }
    if (confirming) {
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_history,
            title = stringResource(R.string.title_confirm_restore_defaults),
            text = AnnotatedString(stringResource(R.string.msg_confirm_restore_defaults)),
            confirmLabel = stringResource(R.string.button_restore),
            onConfirm = {
                confirming = false
                scope.launch {
                    // In the app's scope: leaving the page at once doesn't stop it halfway (review)
                    app.appScope.async(Dispatchers.IO) {
                        app.preferences.restoreDefaults()
                        // The SIM chosen per conversation is a setting too (SPEC §5.17.9); messages and drafts stay
                        runCatching { app.database.sims().deleteAll() }
                    }.await()
                    Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
                    // Last: a language change recreates the activity
                    if (currentLanguageTag(context).isNotEmpty()) setLanguage(context, "")
                }
            },
            onDismiss = { confirming = false },
        )
    }
}
