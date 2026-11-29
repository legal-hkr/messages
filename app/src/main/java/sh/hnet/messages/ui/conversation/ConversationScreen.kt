@file:OptIn(ExperimentalMaterial3Api::class)

package sh.hnet.messages.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.messages.R
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.phone.Region
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.boldNamesResource
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.components.dayLabel
import sh.hnet.messages.ui.components.firstName

/**
 * A conversation (SPEC §5.3, boards 03–05), as stage 1a shows it: read only – the top bar with the participants (opening Details) and Call for a single number, the messages newest at the bottom with their groups and days, older ones read as it scrolls up. The composer comes with stage 1b-1; a sender name shows its note instead, as it will.
 */
@Composable
fun ConversationScreen(model: ConversationViewModel, onBack: () -> Unit, onOpenDetails: () -> Unit, onMessageNumber: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lastFirst = LocalLastFirst.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbars = LocalSnackbars.current
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(model) {
        model.setVisible(true)
        onPauseOrDispose { model.setVisible(false) }
    }
    val single = state.addresses.singleOrNull()
    val title = conversationTitle(context, state.addresses, state.people, lastFirst)
    val subtitle = when {
        state.group -> stringResource(R.string.label_people_count, state.addresses.size)
        single != null && Addresses.kind(single) == AddressKind.NAME -> stringResource(R.string.label_cant_reply)
        single != null && state.people[single] == null && Addresses.kind(single) == AddressKind.NUMBER -> {
            val region = Region.of(context)
            if (PhoneNumbers.isForeign(single, region)) PhoneNumbers.countryName(single, region, locale) else null
        }
        else -> null
    }
    val noApp = stringResource(R.string.msg_no_app_for_link)
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Column(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection)) {
        TopAppBar(
            navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.clickable(enabled = state.loaded, onClick = onOpenDetails),
                ) {
                    ConversationAvatar(state.addresses, state.people, 40.dp)
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        subtitle?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            },
            actions = {
                if (single != null && Addresses.canCall(single)) {
                    TooltipIconButton(R.drawable.ic_call, stringResource(R.string.button_call), {
                        if (!Intents.dial(context, single)) scope.launch { snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) }
                    })
                }
            },
            scrollBehavior = scroll,
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // 75 % of the width, at most 480 dp (SPEC §4.1)
            val bubbleWidth = min(maxWidth * 0.75f, 480.dp)
            if (state.loaded && state.items.isEmpty()) {
                Text(
                    stringResource(R.string.msg_no_messages),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                Messages(state, bubbleWidth, onMoreNeeded = model::loadMore, onMessageNumber = onMessageNumber)
            }
        }
        if (single != null && Addresses.kind(single) == AddressKind.NAME) CantReplyNote(title)
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
}

@Composable
private fun Messages(state: ConversationState, bubbleWidth: Dp, onMoreNeeded: () -> Unit, onMessageNumber: (String) -> Unit) {
    val list = rememberLazyListState()
    // Newest first in a list drawn from the bottom: the conversation opens at its newest message and stays anchored there
    val rows = remember(state.items) { state.items.asReversed() }
    // Read from the list's own layout (state), so it follows each page as it arrives
    val nearOldest by remember {
        derivedStateOf {
            val info = list.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - PREFETCH
        }
    }
    LaunchedEffect(nearOldest, rows.size) { if (nearOldest) onMoreNeeded() }
    // The bubble tapped last shows its own meta line for 4 s (SPEC §4.1)
    var revealed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revealed) {
        if (revealed != null) {
            delay(4_000)
            revealed = null
        }
    }
    LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize()) {
        item(key = "end", contentType = "end") { Spacer(Modifier.size(12.dp)) }
        items(rows, key = { it.key }, contentType = { if (it is ConversationItem.Day) "day" else "bubble" }) { item ->
            when (item) {
                is ConversationItem.Day -> DaySeparator(item)
                is ConversationItem.Bubble -> {
                    val sender = item.message.sender?.let { state.people[it] }
                    val senderName = item.message.sender?.let { address -> sender?.let(::firstName) ?: Addresses.tail(address) }
                    BubbleRow(
                        item,
                        state.group,
                        sender,
                        senderName,
                        bubbleWidth,
                        revealed = revealed == item.key,
                        onTap = { revealed = item.key },
                        onMessageNumber = onMessageNumber,
                    )
                }
            }
        }
    }
}

/** A day's name in the middle, without lines (SPEC §4.1); 16 dp around it. */
@Composable
private fun DaySeparator(item: ConversationItem.Day) {
    Text(
        dayLabel(item.day),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
    )
}

/** A sender name can't be answered (SPEC §5.3.8): the note stands where the composer would. */
@Composable
private fun CantReplyNote(name: String) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(boldNamesResource(R.string.msg_cant_reply, name), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** How close to the oldest message shown the next page is read. */
private const val PREFETCH = 20
