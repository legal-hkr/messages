@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.list

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import sh.hnet.messages.R
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.Snippet
import sh.hnet.messages.model.Who
import sh.hnet.messages.phone.PhoneProblem
import sh.hnet.messages.phone.PhoneProblems
import sh.hnet.messages.phone.PhoneStateWatcher
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.EmptyState
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbarLift
import sh.hnet.messages.ui.components.ProblemCard
import sh.hnet.messages.ui.components.SimChip
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.components.formatCount
import sh.hnet.messages.ui.components.listTime
import sh.hnet.messages.ui.welcome.AccessCards
import sh.hnet.messages.ui.welcome.rememberAccess

/**
 * The conversation list, the app's home (SPEC §5.2, boards 01–02): the access cards, then every conversation newest first. Stage 1a reads only; the search bar (3a), the New conversation button (1b-2), pins, swipes and selection come with their stages – until search, the top bar is the app's name with the app menu.
 */
@Composable
fun ConversationListScreen(onOpenConversation: (Long) -> Unit, onNewConversation: () -> Unit, onOpenSettings: () -> Unit) {
    val model: ConversationListViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val access = rememberAccess()
    LifecycleResumeEffect(Unit) {
        model.refreshAccess()
        onPauseOrDispose { }
    }
    // The role given or taken while on screen (the card's dialog): read again
    LaunchedEffect(access.state.role) { model.refreshAccess() }

    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection)) {
        TopAppBar(
            title = { Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
            actions = { AppMenu(onOpenSettings) },
            scrollBehavior = scroll,
        )
        when (val current = state) {
            ListState.Loading -> Loading()
            ListState.NoRole -> Column(Modifier.fillMaxSize()) {
                AccessCards(access, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                EmptyState(R.drawable.ic_sms, stringResource(R.string.msg_list_needs_role))
            }
            is ListState.Ready -> {
                LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "cards", contentType = "cards") { AccessCards(access, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                    // What keeps the phone from sending, one card at a time (SPEC §5.18)
                    item(key = "phone", contentType = "cards") { PhoneCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                    if (current.rows.isEmpty()) {
                        item(key = "empty", contentType = "empty") { EmptyState(R.drawable.ic_chat, stringResource(R.string.msg_empty_conversations), Modifier.heightIn(min = 480.dp)) }
                    }
                    items(current.rows, key = { it.conversation.threadId }, contentType = { "row" }) { row ->
                        ConversationRowItem(row, onClick = { onOpenConversation(row.conversation.threadId) })
                    }
                    // Room for the FAB under the last row
                    item(key = "bottom", contentType = "inset") { Spacer(Modifier.padding(bottom = 88.dp).windowInsetsBottomHeight(WindowInsets.navigationBars)) }
                }
            }
        }
    }
        // New conversation (SPEC §5.2): a trial of the owner's, 1 Dec 2026, for the whole family – a pill centred at the bottom with its words, as Google's newer apps, over the family's icon-only FAB in the corner; none without the role (nothing could be sent)
        val lift by animateDpAsState(LocalSnackbarLift.current, MaterialTheme.motionScheme.defaultSpatialSpec())
        AnimatedVisibility(
            visible = state is ListState.Ready,
            enter = scaleIn(),
            exit = scaleOut(),
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + lift.coerceAtLeast(0.dp)),
        ) {
            ExtendedFloatingActionButton(
                onClick = onNewConversation,
                icon = { Icon(painterResource(R.drawable.ic_chat), contentDescription = null) },
                text = { Text(stringResource(R.string.title_new_conversation)) },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            )
        }
    }
}

/** Nothing for 300 ms, then the indicator (SPEC §5.2.6): a quick read shows no flash. */
@Composable
private fun Loading() {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        show = true
    }
    if (show) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
}

/** The app menu (SPEC §3.1): Archive, Scheduled, Blocked and Mark all as read join Settings with their stages. */
@Composable
private fun AppMenu(onOpenSettings: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.content_description_more), { open = true })
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.title_settings), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_settings), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(0, 1).shape,
                    onClick = {
                        open = false
                        onOpenSettings()
                    },
                )
            }
        }
    }
}

/** A row (SPEC §5.2.1): the avatar, the name and the snippet, the time and the unread count; unread rows in stronger type. */
@Composable
private fun ConversationRowItem(row: ConversationRow, onClick: () -> Unit) {
    val context = LocalContext.current
    val lastFirst = LocalLastFirst.current
    val conversation = row.conversation
    val unread = conversation.unread > 0
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        ConversationAvatar(conversation.addresses, row.people, 48.dp)
        Column(Modifier.weight(1f)) {
            Text(
                conversationTitle(context, conversation.addresses, row.people, lastFirst),
                style = type.bodyLarge,
                fontWeight = if (unread) FontWeight.SemiBold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SnippetLine(row, unread)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                listTime(conversation.latest.date),
                style = type.labelSmall,
                color = if (unread) colors.primary else colors.onSurfaceVariant,
                fontWeight = if (unread) FontWeight.SemiBold else null,
                maxLines = 1,
            )
            if (unread) UnreadBadge(conversation.unread)
            row.sim?.let { SimChip(it) }
        }
    }
}


/** The unread count (SPEC §5.2.1): `primary`, 20 dp high, "99+" above 99. */
@Composable
private fun UnreadBadge(count: Int) {
    val text = if (count > 99) "99+" else formatCount(count)
    Box(
        Modifier.sizeIn(minWidth = 20.dp, minHeight = 20.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary, maxLines = 1)
    }
}

/** The second line (SPEC §5.2.1): a state, or who wrote and the beginning of what, with an attachment's icon. */
@Composable
private fun SnippetLine(row: ConversationRow, unread: Boolean) {
    val colors = MaterialTheme.colorScheme
    val color = if (unread) colors.onSurface else colors.onSurfaceVariant
    val weight = if (unread) FontWeight.Medium else null
    when (val snippet = row.snippet) {
        Snippet.Sending -> SnippetText(stringResource(R.string.label_sending), color, weight)
        Snippet.Failed -> SnippetText(stringResource(R.string.label_not_sent), colors.error, FontWeight.Medium, R.drawable.ic_error)
        Snippet.Queued -> SnippetText(stringResource(R.string.label_waiting_service), color, weight)
        Snippet.NotDownloaded -> SnippetText(stringResource(R.string.label_mms_message), color, weight, R.drawable.ic_download)
        is Snippet.Draft -> {
            // "Draft:" in primary, medium (SPEC §5.2.1), then the text as the line's other snippets
            val text = buildAnnotatedString {
                withStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)) { append(stringResource(R.string.label_draft)) }
                append(' ')
                append(snippet.text)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        is Snippet.Content -> {
            val body = snippet.text.ifEmpty { snippet.attachment?.let { stringResource(it.label()) }.orEmpty() }
            val text = when (val who = snippet.who) {
                Who.You -> stringResource(R.string.label_you_prefix, body)
                is Who.Member -> stringResource(R.string.label_sender_prefix, row.member ?: who.address, body)
                Who.Nobody -> body
            }
            SnippetText(text, color, weight, snippet.attachment?.icon())
        }
    }
}

@Composable
private fun SnippetText(text: String, color: Color, weight: FontWeight?, @DrawableRes icon: Int? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** An attachment's name in the snippet and the bubble. */
fun AttachmentKind.label(): Int = when (this) {
    AttachmentKind.PHOTO -> R.string.label_photo
    AttachmentKind.VIDEO -> R.string.label_video
    AttachmentKind.AUDIO -> R.string.label_voice_note
    AttachmentKind.CONTACT -> R.string.label_contact
    AttachmentKind.FILE -> R.string.label_file
}

/** An attachment's icon in the snippet and the bubble. */
@DrawableRes
fun AttachmentKind.icon(): Int = when (this) {
    AttachmentKind.PHOTO -> R.drawable.ic_photo
    AttachmentKind.VIDEO -> R.drawable.ic_videocam
    AttachmentKind.AUDIO -> R.drawable.ic_mic
    AttachmentKind.CONTACT -> R.drawable.ic_contact_page
    AttachmentKind.FILE -> R.drawable.ic_attach_file
}

/**
 * The phone's problem for messages (SPEC §5.18, board 16), Dialer's cards: no SIM or a locked one (nothing can be sent or received), airplane mode (with a way to switch it off, as Dialer) and no service – messages wait for service and go when it returns.
 */
@Composable
private fun PhoneCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val signals by remember(context) { PhoneStateWatcher(context.applicationContext).signals() }.collectAsStateWithLifecycle(null)
    when (signals?.let(PhoneProblems::of)) {
        PhoneProblem.NO_SIM -> ProblemCard(R.drawable.ic_no_sim, stringResource(R.string.title_no_sim), stringResource(R.string.msg_no_sim), modifier)
        PhoneProblem.SIM_LOCKED -> ProblemCard(R.drawable.ic_lock, stringResource(R.string.title_sim_locked), stringResource(R.string.msg_sim_locked), modifier)
        PhoneProblem.AIRPLANE -> ProblemCard(
            R.drawable.ic_airplanemode_active,
            stringResource(R.string.title_airplane_mode),
            stringResource(R.string.msg_wait_for_service),
            modifier,
            action = stringResource(R.string.button_open_settings),
            onAction = { openAirplaneSettings(context) },
        )
        PhoneProblem.NO_SERVICE -> ProblemCard(R.drawable.ic_signal_cellular_off, stringResource(R.string.title_no_service), stringResource(R.string.msg_wait_for_service), modifier)
        null -> Unit
    }
}

/** The system's connectivity panel, else its airplane mode page (Dialer's). */
private fun openAirplaneSettings(context: Context) {
    for (action in listOf(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.ACTION_AIRPLANE_MODE_SETTINGS)) {
        try {
            context.startActivity(Intent(action))
            return
        } catch (_: ActivityNotFoundException) {
            // Not on this phone: the next one
        }
    }
}
