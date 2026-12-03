@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.newconversation

import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.model.ContactNumber
import sh.hnet.messages.model.Found
import sh.hnet.messages.ui.components.ContactAvatar
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.welcome.rememberAccess
import sh.hnet.messages.ui.welcome.rememberContactsAsk

/**
 * A new conversation (SPEC §5.5, board 08): the outlined field "To" for names and numbers, as Dialer's and Contacts' search; below it a typed number first ("Send to …"), then the matching contacts. A tap opens the one-to-one conversation (an existing one if there is one) with [onPick]'s number; a contact with several numbers opens them in place. Several recipients: `group_add` beside a number (or a tap while some are chosen) adds it as a chip under the field (Gallery's input chips: avatar, name, remove); Next opens the conversation with exactly them ([onPickMany]). The phone keyboard comes up when the phone has no contacts; with contacts the dial pad button switches to it.
 */
@Composable
fun NewConversationScreen(model: NewConversationViewModel, onBack: () -> Unit, onPick: (String) -> Unit, onPickMany: (List<String>) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val chosen by model.chosen.collectAsStateWithLifecycle()
    val access = rememberAccess()
    val (mayAsk, askContacts) = rememberContactsAsk(access)
    // Access given here (the system's dialog, or its settings and back): the contacts are read; only on a change, not on opening
    var hadAccess by rememberSaveable { mutableStateOf(access.state.contacts) }
    LaunchedEffect(access.state.contacts) {
        if (access.state.contacts && !hadAccess) model.accessChanged()
        hadAccess = access.state.contacts
    }

    // The keyboard: the user's choice, else the phone keyboard when there are no contacts to type names of
    var dialChosen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val dial = dialChosen ?: (state.loaded && !state.contacts)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    var expanded by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    // With chips a tap adds one more; without, it opens the conversation at once (SPEC §5.5)
    val add: (String, String, Long) -> Unit = { number, label, contactId -> model.add(normalized(number), label, contactId) }
    val pick: (String, String, Long) -> Unit = { number, label, contactId ->
        if (chosen.isEmpty()) onPick(normalized(number)) else add(number, label, contactId)
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))) {
        TopAppBar(
            navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
            title = { Text(stringResource(R.string.title_new_conversation), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
        )
        OutlinedTextField(
            state = model.query,
            label = { Text(stringResource(R.string.label_to)) },
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = if (dial) KeyboardType.Phone else KeyboardType.Text, imeAction = ImeAction.Go),
            // Go on a complete number writes to it, as its row would
            onKeyboardAction = { model.typedNow()?.takeIf { it.complete }?.let { pick(it.number, it.display, 0) } },
            trailingIcon = if (state.contacts) {
                {
                    TooltipIconButton(
                        R.drawable.ic_dialpad,
                        stringResource(R.string.content_description_dialpad),
                        { dialChosen = !dial },
                        colors = if (dial) IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary) else IconButtonDefaults.iconButtonColors(),
                    )
                }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
        )
        // The recipients chosen, as chips under the field
        if (chosen.isNotEmpty()) {
            // At most three rows' height, scrolling beyond: the results and Next keep their room above the keyboard (review)
            FlowRow(Modifier.fillMaxWidth().heightIn(max = 152.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chosen.forEach { recipient -> RecipientChip(recipient, state.people[recipient.contactId], onRemove = { model.remove(recipient) }) }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
            state.typed?.let { typed ->
                item(key = "typed", contentType = "typed") { TypedRow(typed, onClick = { pick(typed.number, typed.display, 0) }, onAdd = { add(typed.number, typed.display, 0) }) }
            }
            when {
                !state.loaded -> Unit
                !state.access -> item(key = "access", contentType = "note") {
                    Note(stringResource(R.string.msg_no_contacts_access_new)) {
                        FilledTonalButton(onClick = askContacts) { Text(stringResource(if (mayAsk) R.string.button_allow else R.string.button_open_app_settings)) }
                    }
                }
                !state.contacts -> item(key = "none", contentType = "note") { Note(stringResource(R.string.msg_no_contacts_new)) }
                state.results.isEmpty() && state.typed == null -> item(key = "nothing", contentType = "note") {
                    Note(stringResource(R.string.msg_no_results, model.query.text.toString().trim()))
                }
            }
            items(state.results, key = { it.recipient.contactId }, contentType = { "contact" }) { found ->
                val person = state.people[found.recipient.contactId] ?: return@items
                val open = found.recipient.contactId in expanded
                val id = found.recipient.contactId
                val name = found.recipient.name
                ResultRow(
                    found,
                    person,
                    open,
                    onClick = {
                        val numbers = found.recipient.numbers
                        when {
                            found.number != null -> pick(found.number.number, name, id)
                            numbers.size == 1 -> pick(numbers.single().number, name, id)
                            open -> expanded = expanded - id
                            else -> expanded = expanded + id
                        }
                    },
                    onPick = { pick(it.number, name, id) },
                    onAdd = { add(it.number, name, id) },
                )
            }
        }
        // Next with at least one chip (SPEC §5.5): a 56 dp filled button above the keyboard
        if (chosen.isNotEmpty()) {
            Button(
                // A complete number still in "To" goes too (review: it was left out)
                onClick = {
                    val typed = model.typedNow()?.takeIf { it.complete }?.number?.let { normalized(it) }
                    onPickMany((chosen.map { it.number } + listOfNotNull(typed)).distinct())
                },
                modifier = Modifier.fillMaxWidth().padding(16.dp).height(56.dp),
            ) {
                Text(stringResource(R.string.button_next))
            }
        }
    }
}

/** A chosen recipient (SPEC §5.5): an input chip with the contact's avatar (the dial pad for a typed number), its name or number, and × to take it away. */
@Composable
private fun RecipientChip(recipient: Chosen, person: Person?, onRemove: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(recipient.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        avatar = {
            if (person != null) ContactAvatar(person, InputChipDefaults.AvatarSize) else Icon(painterResource(R.drawable.ic_dialpad), contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize))
        },
        trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.content_description_remove_recipient, recipient.label), modifier = Modifier.size(InputChipDefaults.IconSize)) },
    )
}

/** "Send to …" with the dial pad avatar; disabled with "Enter the full number" while the number is too short. */
@Composable
private fun TypedRow(typed: TypedNumber, onClick: () -> Unit, onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(enabled = typed.complete, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(colors.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_dialpad), contentDescription = null, tint = colors.onSecondaryContainer, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.label_send_to_number, typed.display),
                style = MaterialTheme.typography.bodyLarge,
                color = if (typed.complete) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!typed.complete) Text(stringResource(R.string.msg_enter_full_number), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        if (typed.complete) TooltipIconButton(R.drawable.ic_group_add, stringResource(R.string.content_description_add_recipient), onAdd)
    }
}

/**
 * A contact: avatar, name (the match highlighted), and its number with its type, or "Numbers: 2" with a chevron; open, its numbers below as a small segmented group, one tap picks.
 */
@Composable
private fun ResultRow(found: Found, person: Person, open: Boolean, onClick: () -> Unit, onPick: (ContactNumber) -> Unit, onAdd: (ContactNumber) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val recipient = found.recipient
    val several = recipient.numbers.size > 1 && found.number == null
    // Open only while its numbers show (a number query shows the matching one instead)
    val open = open && several
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = if (open) 8.dp else 0.dp)
            .then(if (open) Modifier.clip(shape).background(colors.surfaceContainer) else Modifier),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(horizontal = if (open) 8.dp else 16.dp, vertical = 8.dp),
        ) {
            ContactAvatar(person, 40.dp)
            Column(Modifier.weight(1f)) {
                Text(highlighted(recipient.name, found.range.takeIf { found.number == null }), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = when {
                    found.number != null -> numberLine(found.number, found.range, typeLabel(context, found.number))
                    several -> AnnotatedString(stringResource(R.string.label_numbers_count, recipient.numbers.size))
                    else -> recipient.numbers.single().let { numberLine(it, null, typeLabel(context, it)) }
                }
                Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (several) {
                Icon(painterResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more), contentDescription = null, tint = colors.onSurfaceVariant)
            } else {
                // One number (or the one a number query found): added as a recipient
                val number = found.number ?: recipient.numbers.single()
                TooltipIconButton(R.drawable.ic_group_add, stringResource(R.string.content_description_add_recipient), { onAdd(number) })
            }
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = 64.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                recipient.numbers.forEachIndexed { index, number ->
                    val top = if (index == 0) 16.dp else 4.dp
                    val bottom = if (index == recipient.numbers.lastIndex) 16.dp else 4.dp
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
                            .background(colors.surfaceContainerHigh)
                            .clickable { onPick(number) }
                            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(number.display, style = MaterialTheme.typography.bodyLarge)
                            Text(typeLabel(context, number), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        }
                        TooltipIconButton(R.drawable.ic_group_add, stringResource(R.string.content_description_add_recipient), { onAdd(number) })
                    }
                }
            }
        }
    }
}

/** A quiet sentence in place of the list (no contacts, no access, nothing found), with an action when one helps. */
@Composable
private fun Note(text: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

private fun typeLabel(context: android.content.Context, number: ContactNumber): String = Phone.getTypeLabel(context.resources, number.type, number.label).toString()

/** "602 114 870, mobile", the number's match highlighted. */
@Composable
private fun numberLine(number: ContactNumber, range: IntRange?, type: String): AnnotatedString = buildAnnotatedString {
    append(highlighted(number.display, range))
    append(", ")
    append(type)
}

/** [text] with [range] in the primary color, as Dialer's and Contacts' search. */
@Composable
private fun highlighted(text: String, range: IntRange?): AnnotatedString {
    val style = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    if (range == null || range.first < 0 || range.last >= text.length) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text.substring(0, range.first))
        withStyle(style) { append(text.substring(range.first, range.last + 1)) }
        append(text.substring(range.last + 1))
    }
}

/** A number as it is sent: without separators; a sender name with letters (a contact saved as "ING") as it is – normalizing turns letters into keypad digits, another address (review). */
private fun normalized(number: String): String = if (number.any { it.isLetter() }) number.trim() else PhoneNumberUtils.normalizeNumber(number).ifEmpty { number }
