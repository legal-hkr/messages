@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.blocking

import android.app.LocaleManager
import android.content.Context
import android.graphics.Rect
import android.telephony.TelephonyManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.model.NumberRule
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.RulePrefixes
import sh.hnet.messages.phone.Region
import sh.hnet.messages.ui.components.DialogConfirmButton
import sh.hnet.messages.ui.components.DialogDismissButton
import sh.hnet.messages.ui.components.LocalMessageScope
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.MAIN_ACTION_CLEARANCE
import sh.hnet.messages.ui.components.MainActionButton
import sh.hnet.messages.ui.components.MainActionItem
import sh.hnet.messages.ui.components.MainActionMenu
import sh.hnet.messages.ui.components.ProblemCard
import sh.hnet.messages.ui.components.SettingsGroup
import sh.hnet.messages.ui.components.SettingsNavigationRow
import sh.hnet.messages.ui.components.SettingsNote
import sh.hnet.messages.ui.components.SettingsPage
import sh.hnet.messages.ui.components.SettingsSwitchRow
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.groupShapes
import sh.hnet.messages.ui.components.mainActionPlace
import sh.hnet.messages.ui.components.menuScroll
import sh.hnet.messages.ui.components.settingsRowColors
import sh.hnet.messages.ui.welcome.AccessHolder
import sh.hnet.messages.ui.welcome.rememberContactsAsk

/**
 * Settings › Blocking's rules (SPEC §5.11, board 12; Dialer's look with one action – into the Blocked folder): switches for Unknown senders, Sender names and Short codes, rows to Prefixes and countries and to Words with what they hold; then Remove after 30 days. Rules over numbers need the contacts (without them they catch no number): the contacts card says so when such a rule is on.
 */
@Composable
internal fun RulesSection(access: AccessHolder, onOpenPrefixes: () -> Unit, onOpenWords: () -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val rules by app.preferences.blocking.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    val current = rules ?: return
    val locale = LocalConfiguration.current.locales[0]
    val (mayAskContacts, askContacts) = rememberContactsAsk(access)
    // Words too: without the contacts they catch only sender names (review)
    if ((current.unknown || current.shortCodes || current.numbers.isNotEmpty() || current.words.isNotEmpty()) && !access.state.contacts) {
        ProblemCard(
            R.drawable.ic_person,
            stringResource(R.string.title_no_contacts_access),
            stringResource(R.string.msg_rules_need_contacts),
            action = stringResource(if (mayAskContacts) R.string.button_allow else R.string.button_open_app_settings),
            onAction = askContacts,
        )
    }
    SettingsGroup(stringResource(R.string.title_rules)) {
        row { shapes ->
            SettingsSwitchRow(shapes, R.drawable.ic_person_off, stringResource(R.string.label_rule_unknown), current.unknown, { scope.launch { app.preferences.setBlockUnknown(it) } }, stringResource(R.string.desc_rule_unknown))
        }
        row { shapes ->
            SettingsSwitchRow(shapes, R.drawable.ic_apartment, stringResource(R.string.label_rule_names), current.names, { scope.launch { app.preferences.setBlockNames(it) } }, stringResource(R.string.desc_rule_names))
        }
        row { shapes ->
            SettingsSwitchRow(shapes, R.drawable.ic_tag, stringResource(R.string.label_rule_short_codes), current.shortCodes, { scope.launch { app.preferences.setBlockShortCodes(it) } }, stringResource(R.string.desc_rule_short_codes))
        }
        row { shapes ->
            SettingsNavigationRow(shapes, R.drawable.ic_public, stringResource(R.string.label_rule_prefixes), current.numbers.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name(locale) } ?: stringResource(R.string.desc_rule_prefixes), onClick = onOpenPrefixes)
        }
        row { shapes ->
            SettingsNavigationRow(shapes, R.drawable.ic_text_fields, stringResource(R.string.label_rule_words), current.words.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: stringResource(R.string.desc_rule_words), onClick = onOpenWords)
        }
    }
    SettingsNote(stringResource(R.string.msg_rules_note))
    SettingsGroup {
        row { shapes ->
            SettingsSwitchRow(shapes, R.drawable.ic_auto_delete, stringResource(R.string.label_remove_old), current.removeOld, { scope.launch { app.preferences.setBlockRemoveOld(it) } }, stringResource(R.string.desc_remove_old))
        }
    }
}

/** A number rule's name: the prefix grouped ("+48 22 800") or the country in the app's language. */
private fun NumberRule.name(locale: Locale): String = when (this) {
    is NumberRule.Prefix -> RulePrefixes.format(prefix)
    is NumberRule.Country -> PhoneNumbers.country(region, locale).name
}

/**
 * Prefixes and countries (SPEC §5.11; Dialer's page with one action): a row each – the prefix or the country with its flag – with Delete at the end and Undo; Add at the bottom unfolding into Prefix and Country, each opening its dialog. Empty: one sentence.
 */
@Composable
fun PrefixesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as MessagesApplication
    val snackbars = LocalSnackbars.current
    val messageScope = LocalMessageScope.current
    val rules by app.preferences.blocking.collectAsStateWithLifecycle(null)
    val locale = LocalConfiguration.current.locales[0]
    var adding by rememberSaveable { mutableStateOf<Adding?>(null) }
    val pinned = remember { pinnedRegions(context) }
    val add: (NumberRule) -> Unit = { rule ->
        messageScope.launch { app.preferences.putNumberRule(rule) }
        adding = null
    }
    Box(Modifier.fillMaxSize()) {
        SettingsPage(title = stringResource(R.string.label_rule_prefixes), onBack = onBack) {
            val numbers = rules?.numbers
            when {
                numbers == null -> {}
                numbers.isEmpty() -> EmptyLine(stringResource(R.string.msg_empty_prefixes))
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        numbers.forEachIndexed { index, rule ->
                            SegmentedListItem(
                                shapes = groupShapes(index, numbers.size),
                                colors = settingsRowColors(),
                                leadingContent = (rule as? NumberRule.Country)?.let { { Text(PhoneNumbers.flag(it.region), fontSize = 20.sp) } },
                                trailingContent = {
                                    TooltipIconButton(R.drawable.ic_close, stringResource(R.string.button_delete), {
                                        messageScope.launch {
                                            val at = app.preferences.removeNumberRule(rule) ?: return@launch
                                            snackbars.currentSnackbarData?.dismiss()
                                            val result = snackbars.showSnackbar(resources.getString(R.string.msg_rule_deleted), actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short)
                                            if (result == SnackbarResult.ActionPerformed) app.preferences.putNumberRule(rule, at)
                                        }
                                    })
                                },
                            ) {
                                Text(rule.name(locale), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Spacer(Modifier.height(MAIN_ACTION_CLEARANCE))
                }
            }
        }
        MainActionMenu(
            R.drawable.ic_add,
            stringResource(R.string.button_add_rule),
            listOf(
                MainActionItem(R.drawable.ic_dialpad, R.string.button_rule_prefix) { adding = Adding.PREFIX },
                MainActionItem(R.drawable.ic_public, R.string.button_rule_country) { adding = Adding.COUNTRY },
            ),
            modifier = Modifier.align(Alignment.BottomCenter).mainActionPlace(),
        )
    }
    when (adding) {
        Adding.PREFIX -> AddPrefixDialog(onAdd = add, onDismiss = { adding = null })
        Adding.COUNTRY -> AddCountryDialog(pinned, onAdd = add, onDismiss = { adding = null })
        null -> {}
    }
}

private enum class Adding { PREFIX, COUNTRY }

/**
 * Words (SPEC §5.11): a row each with Delete at the end and Undo; Add word at the bottom opens its dialog. Matched without letter case and Polish letters, as whole words. Empty: one sentence.
 */
@Composable
fun WordsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as MessagesApplication
    val snackbars = LocalSnackbars.current
    val messageScope = LocalMessageScope.current
    val rules by app.preferences.blocking.collectAsStateWithLifecycle(null)
    var adding by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        SettingsPage(title = stringResource(R.string.label_rule_words), onBack = onBack) {
            val words = rules?.words
            when {
                words == null -> {}
                words.isEmpty() -> EmptyLine(stringResource(R.string.msg_empty_words))
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        words.forEachIndexed { index, word ->
                            SegmentedListItem(
                                shapes = groupShapes(index, words.size),
                                colors = settingsRowColors(),
                                trailingContent = {
                                    TooltipIconButton(R.drawable.ic_close, stringResource(R.string.button_delete), {
                                        messageScope.launch {
                                            val at = app.preferences.removeWord(word) ?: return@launch
                                            snackbars.currentSnackbarData?.dismiss()
                                            val result = snackbars.showSnackbar(resources.getString(R.string.msg_rule_deleted), actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short)
                                            if (result == SnackbarResult.ActionPerformed) app.preferences.putWord(word, at)
                                        }
                                    })
                                },
                            ) {
                                Text(word, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    SettingsNote(stringResource(R.string.msg_words_note))
                    Spacer(Modifier.height(MAIN_ACTION_CLEARANCE))
                }
            }
        }
        MainActionButton(R.drawable.ic_add, stringResource(R.string.button_add_word), onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomCenter).mainActionPlace())
    }
    if (adding) {
        AddWordDialog(onAdd = { word ->
            messageScope.launch { app.preferences.putWord(word) }
            adding = false
        }, onDismiss = { adding = false })
    }
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(32.dp),
    )
}

/**
 * Add a prefix (Dialer's dialog without the action): the prefix in a field with the phone keyboard ("+48 22 800", or national in the phone's region), how it will be read under it, Cancel and Add. What isn't a prefix says so in the field.
 */
@Composable
private fun AddPrefixDialog(onAdd: (NumberRule) -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    var text by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf(false) }
    val home = remember { PhoneNumbers.homeRegion ?: Region.of(app) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_add_prefix)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = false
                },
                label = { Text(stringResource(R.string.hint_prefix)) },
                singleLine = true,
                isError = error,
                supportingText = {
                    val read = remember(text, home) { RulePrefixes.parse(text, home)?.let(RulePrefixes::format) }
                    Text(
                        when {
                            error -> stringResource(R.string.error_prefix)
                            read != null -> stringResource(R.string.label_prefix_read_as, read)
                            else -> stringResource(R.string.desc_prefix_example)
                        },
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = {
            DialogConfirmButton(onClick = {
                val prefix = RulePrefixes.parse(text, home)
                if (prefix == null) error = true else onAdd(NumberRule.Prefix(prefix))
            }) { Text(stringResource(R.string.button_add)) }
        },
    )
}

/** Add a country (Dialer's dialog without the action): the country field opening the countries' menu, Cancel and Add, which waits for a country. */
@Composable
private fun AddCountryDialog(pinned: List<String>, onAdd: (NumberRule) -> Unit, onDismiss: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    var region by rememberSaveable { mutableStateOf<String?>(null) }
    val country = remember(region, locale) { region?.let { PhoneNumbers.country(it, locale) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_add_country)) },
        text = { CountryField(country, pinned, locale) { region = it.region } },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = {
            DialogConfirmButton(enabled = region != null, onClick = { region?.let { onAdd(NumberRule.Country(it)) } }) { Text(stringResource(R.string.button_add)) }
        },
    )
}

/** Add a word or phrase: a text field, Cancel and Add; an empty one says so. */
@Composable
private fun AddWordDialog(onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_add_word)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = false
                },
                label = { Text(stringResource(R.string.hint_word)) },
                singleLine = true,
                isError = error,
                supportingText = { Text(stringResource(if (error) R.string.error_word else R.string.desc_word_example)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = {
            DialogConfirmButton(onClick = {
                val word = text.trim().replace(Regex("\\s+"), " ")
                if (word.none { it.isLetterOrDigit() }) error = true else onAdd(word)
            }) { Text(stringResource(R.string.button_add)) }
        },
    )
}

/** The country as a read-only field that opens the countries' menu (Dialer's), the menu held to the room below the field on the screen. */
@Composable
private fun CountryField(country: PhoneNumbers.Country?, pinned: List<String>, locale: Locale, onPick: (PhoneNumbers.Country) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val view = LocalView.current
    val density = LocalDensity.current
    var room by remember { mutableStateOf(Dp.Unspecified) }
    val label = stringResource(R.string.hint_country)
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned { field ->
            val visible = Rect().also(view::getWindowVisibleDisplayFrame)
            val bottom = field.positionOnScreen().y + field.size.height
            room = with(density) { (visible.bottom - bottom).toDp() } - MENU_MARGIN
        },
    ) {
        OutlinedTextField(
            value = country?.name.orEmpty(),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            leadingIcon = country?.let { { Text(it.flag, fontSize = 20.sp) } },
            trailingIcon = { Icon(painterResource(if (picking) R.drawable.ic_arrow_drop_up else R.drawable.ic_arrow_drop_down), contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.matchParentSize().padding(top = 8.dp).clip(MaterialTheme.shapes.extraSmall).clickable(role = Role.DropdownList, onClickLabel = label) { picking = true })
        CountryMenu(picking, pinned, locale, onDismiss = { picking = false }, modifier = Modifier.heightIn(max = room.coerceAtLeast(MENU_MIN))) {
            picking = false
            onPick(it)
        }
    }
}

/** M3's margin between a menu and the screen's edge. */
private val MENU_MARGIN = 48.dp

/** At least a few rows, also low on the screen. */
private val MENU_MIN = 168.dp

/** The countries pinned at the menu's top (Dialer's and Contacts'): the mobile network's, then the phone's region setting's, once when the same. */
private fun pinnedRegions(context: Context): List<String> {
    val settings = context.getSystemService(LocaleManager::class.java)?.systemLocales?.get(0)?.country
    val network = try {
        context.getSystemService(TelephonyManager::class.java)?.networkCountryIso
    } catch (_: UnsupportedOperationException) {
        null
    }
    return listOfNotNull(network, settings).map { it.uppercase(Locale.ROOT) }.filter { it.length == 2 }.distinct()
}

/** The countries' menu (Dialer's): the pinned ones, then every country by name, "Polska (+48)" after its flag. */
@Composable
private fun CountryMenu(expanded: Boolean, pinned: List<String>, locale: Locale, onDismiss: () -> Unit, modifier: Modifier = Modifier, onPick: (PhoneNumbers.Country) -> Unit) {
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismiss, modifier = modifier) {
        val countries = remember(locale) { PhoneNumbers.countries(locale) }
        val pinnedCountries = remember(countries, pinned) { pinned.mapNotNull { region -> countries.firstOrNull { it.region == region } } }
        val groups = listOfNotNull(pinnedCountries.ifEmpty { null }, countries)
        groups.forEachIndexed { group, items ->
            if (group > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(group, groups.size), modifier = if (group == groups.lastIndex) Modifier.menuScroll() else Modifier) {
                items.forEachIndexed { index, country ->
                    DropdownMenuItem(
                        text = { Text("${country.name} (+${country.code})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Text(country.flag, fontSize = 20.sp) },
                        shape = MenuDefaults.itemShape(index, items.size).shape,
                        onClick = { onPick(country) },
                    )
                }
            }
        }
    }
}
