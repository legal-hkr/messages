@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalCoroutinesApi::class, FlowPreview::class, ExperimentalLayoutApi::class)

package sh.hnet.messages.ui.conversation

import android.app.Application
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import sh.hnet.messages.provider.FilePart
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.model.MediaPage
import sh.hnet.messages.ui.components.EmptyState
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.formatAddress
import sh.hnet.messages.ui.components.listTime
import sh.hnet.messages.ui.viewer.LocalMediaOrigins
import sh.hnet.messages.ui.viewer.MediaOrigins
import sh.hnet.messages.ui.viewer.ViewerActions
import sh.hnet.messages.ui.viewer.ViewerHost
import sh.hnet.messages.ui.viewer.mediaOrigin

/** The page's content: the conversation's pictures and videos (newest message first, a message's in their order), its files, its people for the viewer's names. */
data class MediaState(val loaded: Boolean = false, val media: List<MediaPage> = emptyList(), val files: List<FilePart> = emptyList(), val addresses: List<String> = emptyList(), val people: Map<String, Person> = emptyMap())

/** Reads the conversation's media and files, again after every change of the messages; deletes waiting for their Undo left out. */
class MediaViewModel(application: Application, private val threadId: Long) : AndroidViewModel(application) {
    private val app = application as MessagesApplication
    private val senders = java.util.Collections.synchronizedMap(HashMap<Long, String?>())

    /** What the storage has, read again when it changes; the deletes waiting for their Undo are left out in memory, without reading again (review: one delete read it three times). */
    val state: StateFlow<MediaState> = app.store.changes.debounce(200).onStart { emit(Unit) }
        .mapLatest { read() }
        .combine(app.deletes.hidden) { read, hidden -> read.copy(media = read.media.filter { it.messageKey !in hidden }, files = read.files.filter { it.messageKey !in hidden }) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MediaState())

    private fun read(): MediaState = try {
        val addresses = app.store.participants(threadId)
        val group = addresses.size > 1
        // Newest message first, a message's pictures in their own order (review: reversed whole, 1 2 3 showed as 3 2 1)
        val media = app.store.media(threadId, group, senders).groupBy { it.messageId }.values.reversed().flatten()
        val files = app.store.files(threadId)
        val people = (addresses + media.mapNotNull { it.sender }).distinct().mapNotNull { a -> app.people.of(a)?.let { a to it } }.toMap()
        MediaState(true, media, files, addresses, people)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the conversation's media: ${e.javaClass.simpleName}")
        MediaState(loaded = true)
    }

    private companion object {
        const val TAG = "Media"
    }
}

/**
 * Media and files (SPEC §5.6, from the conversation's menu and details): the conversation's pictures and videos as Gallery's grid – four columns, 2 dp apart, 6 dp corners, a month's header (titleSmall, the year only for another year) –, newest first, a tap opening the viewer over the page; its files as rows (icon, name, "PDF (212 KB)", the date), a tap opening them in another app. The two chosen with connected toggle buttons (a choice: decisions-m3 item 1).
 */
@Composable
fun MediaScreen(threadId: Long, onBack: () -> Unit, onOpenAt: (Long, String, Boolean) -> Unit, onDelete: (Set<String>, String) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val model: MediaViewModel = viewModel { MediaViewModel(app, threadId) }
    val state by model.state.collectAsStateWithLifecycle()
    var files by rememberSaveable { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<MediaPage?>(null) }
    // Each part keeps its place when the other is chosen (review)
    val gridState = rememberLazyGridState()
    val filesState = rememberLazyListState()
    val origins = remember { MediaOrigins() }
    val snackbars = LocalSnackbars.current
    val scope = rememberCoroutineScope()
    val noApp = stringResource(R.string.msg_no_app_for_file)
    val lastFirst = LocalLastFirst.current
    CompositionLocalProvider(LocalMediaOrigins provides origins) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                TopAppBar(
                    navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
                    title = { Text(stringResource(R.string.menu_media), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }) },
                    // The bars' room whether they show or not: the viewer hides them, and the grid mustn't move under it (review: the flight back landed on a shifted tile)
                    windowInsets = WindowInsets.statusBarsIgnoringVisibility,
                )
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                    listOf(stringResource(R.string.label_media_pictures) to false, stringResource(R.string.label_media_files) to true).forEachIndexed { index, (label, value) ->
                        ToggleButton(
                            checked = files == value,
                            onCheckedChange = { if (it) files = value },
                            shapes = if (index == 0) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
                            modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                        ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
                when {
                    !state.loaded -> Unit
                    files && state.files.isEmpty() -> EmptyState(R.drawable.ic_attach_file, stringResource(R.string.msg_no_files))
                    !files && state.media.isEmpty() -> EmptyState(R.drawable.ic_photo_library, stringResource(R.string.msg_no_media))
                    files -> {
                        val actions = MmsBubbleActions(open = { attachment ->
                            scope.launch { if (!Attachments.open(context, attachment)) snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) }
                        })
                        LazyColumn(Modifier.fillMaxSize(), state = filesState) {
                            items(state.files, key = { it.attachment.id }) { file ->
                                // The whole item opens it, its date too (review)
                                Column(Modifier.fillMaxWidth().clickable { actions.open(file.attachment) }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    FileRow(file.attachment, actions)
                                    Text(listTime(file.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 52.dp, top = 2.dp))
                                }
                            }
                            item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBarsIgnoringVisibility)) }
                        }
                    }
                    else -> MediaGrid(state.media, gridState, onOpen = { viewing = it })
                }
            }
            viewing?.let { start ->
                val you = stringResource(R.string.label_you)
                val deletedOne = stringResource(R.string.msg_message_deleted)
                val actions = remember(state.addresses, state.people, lastFirst, you) {
                    ViewerActions(
                        nameOf = { page ->
                            val address = if (page.own) null else page.sender ?: state.addresses.singleOrNull()
                            when {
                                page.own -> you
                                address == null -> ""
                                else -> state.people[address]?.shownName(lastFirst) ?: formatAddress(context, address)
                            }
                        },
                        // Show in conversation: the conversation at that message; Details: there, with its details open (review: the two did the same). The viewer goes first
                        showInConversation = { page, _ ->
                            viewing = null
                            onOpenAt(threadId, page.messageKey, false)
                        },
                        details = { page ->
                            viewing = null
                            onOpenAt(threadId, page.messageKey, true)
                        },
                        delete = { page -> onDelete(setOf(page.messageKey), deletedOne) },
                        messageScope = scope,
                    )
                }
                // The viewer's pages in the grid's order, newest first – the next page is the next tile, as in Gallery (owner, 3 Dec 2026: they went the other way); the conversation's own viewer keeps the oldest left, as its messages
                ViewerHost(start, state.media, actions, onClose = { viewing = null })
            }
        }
    }
}

/** Gallery's grid (its default four columns, 2 dp apart, 6 dp corners) with a header for each month, newest first; a video's tile with its play mark. */
@Composable
private fun MediaGrid(media: List<MediaPage>, state: LazyGridState, onOpen: (MediaPage) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val today = remember { LocalDate.now() }
    val months = remember(media) { media.groupBy { YearMonth.from(Instant.ofEpochMilli(it.date).atZone(ZoneId.systemDefault())) } }
    val shape = RoundedCornerShape(6.dp)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cell = (maxWidth - 2.dp * (COLUMNS - 1)) / COLUMNS
        LazyVerticalGrid(
            columns = GridCells.Fixed(COLUMNS),
            state = state,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            months.forEach { (month, pages) ->
                item(key = "m$month", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                    val pattern = if (month.year == today.year) "LLLL" else "LLLL y"
                    val text = month.format(DateTimeFormatter.ofPattern(pattern, locale)).replaceFirstChar { it.titlecase(locale) }
                    Text(
                        text,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                    )
                }
                items(pages, key = { it.partId }, contentType = { if (it.video) "video" else "picture" }) { page ->
                    val tile = Modifier.aspectRatio(1f).mediaOrigin(page.partId.toString(), shape).clip(shape).clickable { onOpen(page) }
                    if (page.video) VideoCell(page, cell, tile) else MmsImage(page.partId, cell, tile, square = true)
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBarsIgnoringVisibility)) }
        }
    }
}

/** A video's tile: its first frame, cut square, with the play mark. */
@Composable
private fun VideoCell(page: MediaPage, size: androidx.compose.ui.unit.Dp, modifier: Modifier) {
    val context = LocalContext.current
    // A frame covering the square: one fitted to its width alone came out blurry when cropped (review)
    val px = with(LocalDensity.current) { size.roundToPx() } * 2
    val frame by produceState(VideoFrames.peek(page.partId, px), page.partId, px) { value = VideoFrames.load(context, page.partId, px) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        frame?.bitmap?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_play_arrow_filled), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
        }
    }
}

private const val COLUMNS = 4
