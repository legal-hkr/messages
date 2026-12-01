@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui.viewer

import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.messages.R
import sh.hnet.messages.model.MediaPage
import sh.hnet.messages.model.Playback
import sh.hnet.messages.model.ViewerPages
import sh.hnet.messages.ui.components.LocalSnackbarRaise
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.dateTime
import sh.hnet.messages.ui.conversation.Attachments

/**
 * What the viewer does that belongs to the conversation under it.
 *
 * @param nameOf Who sent a page's message ("You" for one's own)
 * @param showInConversation The conversation scrolls to the page's message, then calls `ready` (the viewer flies back into it)
 * @param details The message's details sheet
 * @param delete The message deleted with Undo
 * @param messageScope Where the viewer's snackbars run, so they outlive it
 */
class ViewerActions(
    val nameOf: (MediaPage) -> String,
    val showInConversation: (MediaPage, ready: () -> Unit) -> Unit,
    val details: (MediaPage) -> Unit,
    val delete: (MediaPage) -> Unit,
    val messageScope: CoroutineScope,
)

/**
 * The picture flying between its bubble and the viewer (Gallery's flight): the picture decoded for the screen, cropped to a moving rect, over a fading backdrop.
 */
private class Flight(val image: ImageBitmap, val from: Rect, val to: Rect, val fromCorners: Corners, val toCorners: Corners, val fromBackdrop: Float, val toBackdrop: Float) {
    val progress = Animatable(0f)

    suspend fun run() {
        progress.animateTo(1f, tween(FLIGHT_MS, easing = StandardEasing))
    }
}

private const val FLIGHT_MS = 350

/** Longest wait, after landing, for the viewer to show the page before it takes over from the still. */
private const val LANDING_WAIT_MS = 500L

/** Longest wait for the picture to fly before the viewer fades in without a flight. */
private const val DECODE_WAIT_MS = 300L

/**
 * The viewer over the conversation (SPEC §5.7, board 10; Gallery's viewer host): it flies the picture or the video's frame out of its bubble on open – the bubble grows into the viewer – and back into it on close, from wherever a swipe down left it; it fades instead when the bubble isn't on screen. The pages are the conversation's pictures and videos ([pages], null until read: the page tapped meanwhile).
 */
@Composable
fun ViewerHost(start: MediaPage, pages: List<MediaPage>?, actions: ViewerActions, onClose: () -> Unit) {
    val context = LocalContext.current
    val origins = LocalMediaOrigins.current
    val scope = rememberCoroutineScope()
    val longSide = screenLongSide()
    var size by remember { mutableStateOf(IntSize.Zero) }
    var flight by remember { mutableStateOf<Flight?>(null) }
    // The viewer itself is visible (not while the still flies)
    var shown by remember { mutableStateOf(false) }
    var current by remember { mutableLongStateOf(start.partId) }
    val loaded = remember { mutableStateOf(emptySet<Long>()) }
    // The pictures of the last pages drawn, for the flight back (the pager keeps only its neighbours)
    val decoded = remember { LinkedHashMap<Long, ImageBitmap>() }
    // Until the conversation's media are read with the page tapped among them (a message just arrived may not be in the first read), that page alone; afterwards
    // the list as it is, so a deleted message's pages leave and an empty list closes the viewer
    var seen by remember { mutableStateOf(false) }
    if (!seen && pages != null && pages.any { it.partId == start.partId }) seen = true
    val shownPages = if (seen && pages != null) pages else listOf(start)
    // Closing has begun (Back while the picture was still decoded): the flight out doesn't start any more
    var closing by remember { mutableStateOf(false) }

    // The bubble's picture stays empty while it is in the viewer or flying
    SideEffect { origins.hiddenKey = if (shown || flight != null) current.toString() else null }
    DisposableEffect(origins) { onDispose { origins.hiddenKey = null } }

    /** The still a page flies as: the picture decoded for the screen, or the video's frame. */
    suspend fun still(page: MediaPage): ImageBitmap? {
        decoded[page.partId]?.let { return it }
        return when {
            page.video -> ViewerFrames.load(context, page.partId, size)?.asImageBitmap()
            // An animation flies as its first frame (Gallery: as its tile's still), then moves in the viewer
            ViewerPictures.mayAnimate(page.contentType) -> ViewerPictures.firstFrame(context, page.partId, longSide)
            else -> (ViewerPictures.screen(context, page.partId, page.contentType, longSide) as? Picture.Still)?.image
        }
    }

    // Fly out of the bubble on open
    LaunchedEffect(Unit) {
        val key = start.partId
        val screen = snapshotFlow { size }.first { it != IntSize.Zero }
        val origin = origins[key.toString()]
        // Awaited, not run, under the timeout: a decode on the IO threads can't be interrupted, so the wait could last as long as it does
        val decoding = if (origin != null && origin.visible) scope.async { still(start) } else null
        val picture = decoding?.let { withTimeoutOrNull(DECODE_WAIT_MS) { it.await() } }
        if (closing) return@LaunchedEffect
        if (origin != null && picture != null && picture.height > 0) {
            val out = Flight(
                image = picture,
                from = origin.bounds,
                to = Rect(Offset.Zero, screen.toSize()).fitted(picture.width.toFloat() / picture.height),
                fromCorners = origin.corners, toCorners = Corners.all(0f), fromBackdrop = 0f, toBackdrop = 1f,
            )
            flight = out
            out.run()
            // Closed meanwhile (Back during the flight): the flight back has taken over
            if (flight !== out) return@LaunchedEffect
            // Let the viewer show the page under the still before it goes, so nothing blinks
            withTimeoutOrNull(LANDING_WAIT_MS) { snapshotFlow { key in loaded.value }.first { it } }
            if (flight !== out) return@LaunchedEffect
            shown = true
            withFrameNanos { }
            if (flight === out) flight = null
        } else {
            shown = true
        }
    }

    // Fly back into the bubble, from where the swipe left the page
    val requestClose: (ViewerCloseFrom, Long) -> Boolean = requestClose@{ from, id ->
        closing = true
        current = id
        val origin = origins[id.toString()]
        val page = shownPages.firstOrNull { it.partId == id }
        val picture = decoded[id] ?: page?.takeIf { it.video }?.let { ViewerFrames.peek(it.partId, size)?.asImageBitmap() }
        if (origin == null || !origin.visible || picture == null || picture.height <= 0 || size == IntSize.Zero) return@requestClose false
        val screen = Rect(Offset.Zero, size.toSize())
        val back = Flight(
            image = picture,
            from = screen.fitted(picture.width.toFloat() / picture.height).transformed(screen.center, from.scale, from.offsetY),
            to = origin.bounds,
            fromCorners = Corners.all(from.cornerPx), toCorners = origin.corners, fromBackdrop = from.backdropAlpha, toBackdrop = 0f,
        )
        flight = back
        shown = false
        scope.launch {
            back.run()
            // The flight stays until the viewer is gone, then the bubble shows its picture again in its place
            onClose()
        }
        true
    }

    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (shown) 1f else 0f }) {
            ViewerScreen(
                shownPages, start.partId, actions,
                revealed = shown,
                onPage = { current = it },
                onLoaded = { id, image ->
                    loaded.value += id
                    if (image != null) {
                        decoded.remove(id)
                        decoded[id] = image
                        while (decoded.size > 3) decoded.remove(decoded.keys.first())
                    }
                },
                onClose = onClose,
                onRequestClose = requestClose,
            )
        }
        flight?.let { FlightLayer(it) }
    }
}

@Composable
private fun FlightLayer(flight: Flight) {
    val progress = flight.progress.value
    val rect = lerp(flight.from, flight.to, progress)
    val corners = Corners.lerp(flight.fromCorners, flight.toCorners, progress)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = lerp(flight.fromBackdrop, flight.toBackdrop, progress))))
    Image(
        bitmap = flight.image,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints.fixed(rect.width.roundToInt().coerceAtLeast(0), rect.height.roundToInt().coerceAtLeast(0)))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(rect.left.roundToInt(), rect.top.roundToInt()) }
            }
            .clip(AbsoluteRoundedCornerShape(corners.topLeft, corners.topRight, corners.bottomRight, corners.bottomLeft)),
    )
}

/** The rect after the swipe's transform of the viewer: scaled about [pivot], then moved down by [offsetY]. */
private fun Rect.transformed(pivot: Offset, scale: Float, offsetY: Float): Rect = Rect(
    left = pivot.x + (left - pivot.x) * scale,
    top = pivot.y + (top - pivot.y) * scale + offsetY,
    right = pivot.x + (right - pivot.x) * scale,
    bottom = pivot.y + (bottom - pivot.y) * scale + offsetY,
)

/**
 * The full-screen viewer (SPEC §5.7; Gallery's viewer): a pager over the conversation's pictures and videos, oldest left, kept by part; zoom by pinch and double tap; the chrome toggled by a tap together with the system bars; swipe down to close. Top bar: Back, who sent it and when, More (Copy picture, Open with). Floating toolbar: Save to gallery, Share, Show in conversation, Details, Delete message last in the error color (Undo). Videos play when their page settles, with Gallery's playback card above the toolbar.
 *
 * @param onLoaded A page's picture is drawn (the flight in hands over to it), with the still for the flight back
 * @param onRequestClose Asked first on closing: true when the host flies the page back into its bubble, else the viewer fades
 */
@Composable
private fun ViewerScreen(
    pages: List<MediaPage>,
    start: Long,
    actions: ViewerActions,
    revealed: Boolean,
    onPage: (Long) -> Unit,
    onLoaded: (Long, ImageBitmap?) -> Unit,
    onClose: () -> Unit,
    onRequestClose: (ViewerCloseFrom, Long) -> Boolean,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val snackbars = LocalSnackbars.current
    val clipboard = LocalClipboard.current
    val ids = remember(pages) { pages.map { it.partId } }
    val byId = remember(pages) { pages.associateBy { it.partId } }
    var currentId by rememberSaveable { mutableLongStateOf(start) }
    val pager = rememberPagerState(initialPage = ids.indexOf(start).coerceAtLeast(0)) { ids.size }
    val dismiss = rememberViewerDismissState()
    var chrome by rememberSaveable { mutableStateOf(true) }
    // The chrome fades in once the flight has landed and goes while the viewer is swiped or flown away
    val chromeShown = chrome && !dismiss.active && revealed
    // One video player for this opening
    val player = remember { ViewerPlayer(context) }
    DisposableEffect(player) { onDispose { player.release() } }
    val playback by player.state.collectAsStateWithLifecycle()
    // The app leaving the screen pauses the video
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback.part?.let { player.pauseFor(it) } }
    // A zoomed picture's drag past its edge moves the pages; released, they settle by how far and how fast
    val flingPx = with(density) { 400.dp.toPx() }
    val handoff = remember { PagerHandoff() }
    fun settlePages(vx: Float) {
        scope.launch {
            val position = pager.currentPage + pager.currentPageOffsetFraction
            val target = when {
                vx < -flingPx -> floor(position).toInt() + 1
                vx > flingPx -> ceil(position).toInt() - 1
                else -> position.roundToInt()
            }.coerceIn(0, (pager.pageCount - 1).coerceAtLeast(0))
            try {
                pager.animateScrollToPage(target)
            } finally {
                handoff.active = false
            }
        }
    }
    // Each use of the chrome or the card restarts its 4 s while a video plays
    var touched by remember { mutableIntStateOf(0) }

    /**
     * The page on screen now: the settled one, or – while the pages are still moving, or were stopped between two by the touch that swipes down – the nearer one. The settled page alone lagged behind: after quick swipes back and forth the viewer flew back to a picture seen before (owner's test).
     */
    fun shownId(): Long = if (pager.isScrollInProgress || pager.currentPageOffsetFraction != 0f) ids.getOrNull(pager.currentPage) ?: currentId else currentId

    fun close() {
        if (dismiss.closing) return
        val id = shownId()
        if (id != currentId) {
            currentId = id
            onPage(id)
        }
        if (onRequestClose(dismiss.closeFrom(with(density) { 28.dp.toPx() }), id)) {
            dismiss.markClosing()
        } else {
            scope.launch {
                dismiss.fadeOut()
                onClose()
            }
        }
    }
    BackHandler { close() }

    // The page settled on is the current one. Restarted with every new list, it skips what it sees at once: after a change of the list that is the old index over the new list
    LaunchedEffect(pager, ids) {
        snapshotFlow { if (handoff.active) null else pager.settledPage }.filterNotNull().drop(1).collect { page ->
            ids.getOrNull(page)?.let { id ->
                currentId = id
                onPage(id)
            }
        }
    }
    // The pages changed under the viewer (read in full, a message deleted): the current page stays, or the next one takes its place
    val before = remember { arrayOf(ids) }
    LaunchedEffect(ids) {
        val follow = ViewerPages.follow(currentId, before[0], ids)
        before[0] = ids
        if (follow == null) {
            onClose()
            return@LaunchedEffect
        }
        if (follow != currentId) {
            currentId = follow
            onPage(follow)
        }
        val index = ids.indexOf(follow)
        if (index >= 0 && pager.currentPage != index) pager.scrollToPage(index)
    }

    // The system bars with the chrome the user toggles – not with its going away while the viewer closes
    val view = LocalView.current
    val window = activity?.window
    val barsShown = chrome || dismiss.active
    LaunchedEffect(barsShown, window) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) } ?: return@LaunchedEffect
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (barsShown) controller.show(WindowInsetsCompat.Type.systemBars()) else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(window) {
        onDispose {
            window?.let { WindowCompat.getInsetsController(it, view).show(WindowInsetsCompat.Type.systemBars()) }
            window?.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
    }
    // The shell's snackbars above the toolbar while the viewer is open
    val raise = LocalSnackbarRaise.current
    val navigation = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    DisposableEffect(raise, navigation) {
        raise.value = navigation + SNACKBAR_ABOVE
        onDispose { raise.value = 0.dp }
    }

    val page = byId[currentId]
    // HDR as Gallery's viewer (owner, 1 Dec 2026: MMS photos keep their gain map): the window in HDR while an HDR picture is the page shown, the viewer revealed and its toggle not at SDR; switched at once (Gallery: easing looked worse)
    val hdrOf = remember { mutableStateMapOf<Long, Boolean>() }
    var sdr by remember(currentId) { mutableStateOf(false) }
    val hdr = page?.video == false && hdrOf[currentId] == true
    LaunchedEffect(currentId, hdr, sdr, revealed, window) {
        window?.colorMode = if (hdr && !sdr && revealed) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
    }
    val video = page?.video == true
    // The screen stays on while a video plays
    val keepOn = video && playback.playing
    DisposableEffect(keepOn) {
        if (keepOn) view.keepScreenOn = true
        onDispose { if (keepOn) view.keepScreenOn = false }
    }
    // A video plays when its page settles and pauses when it is left – once per arrival
    val arrived = remember { arrayOfNulls<Long>(1) }
    LaunchedEffect(currentId, video) {
        if (page == null) return@LaunchedEffect
        if (!video) {
            arrived[0] = null
            playback.part?.let { player.pauseFor(it) }
            return@LaunchedEffect
        }
        if (arrived[0] == page.partId) return@LaunchedEffect
        arrived[0] = page.partId
        player.show(page.partId)
    }
    // A long video stopped on its last frame: the chrome comes back and stays until it plays again; a video that can't be played keeps it all the time
    val broken = video && playback.part == currentId && playback.error
    LaunchedEffect(playback.ended, video, broken) {
        if (video && playback.ended || broken) chrome = true
    }
    // The chrome hides 4 s after the last touch while a video plays; paused, it stays
    LaunchedEffect(chrome, video, playback.playing, touched) {
        if (chrome && video && playback.playing && !broken) {
            delay(Playback.CHROME_HIDE_MS)
            chrome = false
        }
    }

    val saved = stringResource(R.string.msg_saved_to_gallery)
    val show = stringResource(R.string.button_show)
    val notSaved = stringResource(R.string.error_save_to_gallery)
    val unreadable = stringResource(R.string.error_read_attachment)
    val noApp = stringResource(R.string.msg_no_app_for_file)
    fun say(message: String, action: String? = null, onAction: () -> Unit = {}) {
        actions.messageScope.launch {
            snackbars.currentSnackbarData?.dismiss()
            if (snackbars.showSnackbar(message, actionLabel = action, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) onAction()
        }
    }
    fun openWith(target: MediaPage) {
        scope.launch { if (!Attachments.open(context, target.attachment, choose = true)) say(noApp) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = dismiss.backdropAlpha))
            .onSizeChanged { dismiss.containerHeight = it.height }
            // Above the pager, so it doesn't move with the pages it moves
            .pagerHandoff(handoff, onDrag = { dx -> pager.dispatchRawDelta(-dx) }, onRelease = ::settlePages)
            .viewerSwipeToDismiss(
                state = dismiss,
                // A video pauses while it is swiped (its frame stands in) and goes on if the swipe settles back. Pages stopped between two by this touch
                // go to the nearer one, so the picture swiped down is whole and the one that flies back
                onStart = {
                    if (pager.currentPageOffsetFraction != 0f) scope.launch { pager.animateScrollToPage(pager.currentPage) }
                    (video && playback.playing).also { if (it) player.togglePlay() }
                },
                onClose = { close() },
                onSettle = { wasPlaying -> if (wasPlaying) player.togglePlay() },
            ),
    ) {
        // The media, moved, scaled and rounded by the swipe (the gesture above reads untransformed positions)
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                translationY = dismiss.offset
                val scale = 1f - 0.15f * dismiss.progress
                scaleX = scale
                scaleY = scale
                alpha = dismiss.contentAlpha
                shape = RoundedCornerShape(28.dp * dismiss.progress)
                clip = dismiss.progress > 0f
            },
        ) {
            HorizontalPager(pager, Modifier.fillMaxSize(), key = { ids[it] }, beyondViewportPageCount = 1) { index ->
                val shown = byId[ids[index]] ?: return@HorizontalPager
                val isCurrent = shown.partId == currentId
                if (shown.video) {
                    VideoPage(
                        shown, player, live = isCurrent && !dismiss.active,
                        onTap = {
                            touched++
                            chrome = !chrome
                        },
                        onOpenWith = { openWith(shown) },
                    )
                    LaunchedEffect(shown.partId) { onLoaded(shown.partId, null) }
                } else {
                    PhotoPage(
                        shown,
                        onTap = { chrome = !chrome },
                        onLoaded = { image -> onLoaded(shown.partId, image) },
                        onOpenWith = { openWith(shown) },
                        zoomKey = isCurrent,
                        pager = handoff,
                        playing = isCurrent && revealed,
                        onHdr = { hdrOf[shown.partId] = it },
                    )
                }
            }
        }

        if (page != null) {
            AnimatedVisibility(chromeShown, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
                TopBar(
                    page,
                    actions.nameOf(page),
                    hdr = hdr,
                    sdr = sdr,
                    onSdr = { sdr = it },
                    onBack = { close() },
                    onCopy = {
                        scope.launch {
                            val clip = Attachments.clip(context, page.attachment)
                            // No snackbar on success: the system shows its own confirmation of a copy
                            if (clip != null) clipboard.setClipEntry(ClipEntry(clip)) else say(unreadable)
                        }
                    },
                    onOpenWith = { openWith(page) },
                )
            }
            val bottomInsets = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            if (video) {
                // The card above the toolbar, 12 dp from the sides (Gallery's portrait card)
                AnimatedVisibility(chromeShown, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter).then(bottomInsets).padding(start = 12.dp, end = 12.dp, bottom = 92.dp)) {
                    PlaybackCard(player, onInteraction = { touched++ }, modifier = Modifier.fillMaxWidth())
                }
            }
            AnimatedVisibility(chromeShown, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter).then(bottomInsets).offset(y = -FloatingToolbarDefaults.ScreenOffset)) {
                Toolbar(
                    onSave = {
                        playback.part?.let { player.pauseFor(it) }
                        actions.messageScope.launch {
                            val item = Attachments.saveToGallery(context, page.attachment, page.date)
                            if (item == null) {
                                say(notSaved)
                            } else {
                                // Show: the saved copy in the gallery app
                                say(saved, show) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(item, Attachments.savedType(page.contentType)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } }
                            }
                        }
                    },
                    onShare = { scope.launch { if (!Attachments.share(context, page.attachment)) say(unreadable) } },
                    onShowInConversation = { actions.showInConversation(page) { close() } },
                    onDetails = { actions.details(page) },
                    onDelete = { actions.delete(page) },
                )
            }
        }
    }
}

/** The snackbars' place above the bottom while the viewer is open: over its toolbar (Gallery's 92 dp). */
private val SNACKBAR_ABOVE = 92.dp

/** The top bar (Gallery's): a `surfaceContainer` band from the top edge, Back, who sent the message and when, More. */
@Composable
private fun TopBar(page: MediaPage, name: String, hdr: Boolean, sdr: Boolean, onSdr: (Boolean) -> Unit, onBack: () -> Unit, onCopy: () -> Unit, onOpenWith: () -> Unit) {
    var more by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Column {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                Text(dateTime(page.date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        navigationIcon = { TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack) },
        actions = {
            // Gallery's HDR toggle: on (HDR) by default, off shows the picture in SDR
            if (hdr) {
                val label = stringResource(if (!sdr) R.string.content_description_show_sdr else R.string.content_description_show_hdr)
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
                    tooltip = { PlainTooltip { Text(label) } },
                    state = rememberTooltipState(),
                ) {
                    FilledTonalIconToggleButton(checked = !sdr, onCheckedChange = { onSdr(!it) }) {
                        Icon(painterResource(R.drawable.ic_hdr_on), contentDescription = label)
                    }
                }
            }
            Box {
                TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.content_description_more), { more = true })
                DropdownMenuPopup(expanded = more, onDismissRequest = { more = false }) {
                    // Copy picture only for pictures: a video can't be pasted as one
                    val items = buildList {
                        if (!page.video) add(Triple(R.drawable.ic_content_copy, R.string.menu_copy_picture, onCopy))
                        add(Triple(R.drawable.ic_open_in_new, R.string.menu_open_with, onOpenWith))
                    }
                    DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                        items.forEachIndexed { index, (icon, label, action) ->
                            DropdownMenuItem(
                                text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp)) },
                                shape = MenuDefaults.itemShape(index, items.size).shape,
                                onClick = {
                                    more = false
                                    action()
                                },
                            )
                        }
                    }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
    )
}

/** The floating toolbar (SPEC §5.7): Save to gallery, Share, Show in conversation, Details, Delete message last in the error color. */
@Composable
private fun Toolbar(onSave: () -> Unit, onShare: () -> Unit, onShowInConversation: () -> Unit, onDetails: () -> Unit, onDelete: () -> Unit) {
    HorizontalFloatingToolbar(expanded = true) {
        TooltipIconButton(R.drawable.ic_download, stringResource(R.string.action_save_to_gallery), onSave)
        TooltipIconButton(R.drawable.ic_share, stringResource(R.string.tooltip_share), onShare)
        TooltipIconButton(R.drawable.ic_chat, stringResource(R.string.action_show_in_conversation), onShowInConversation)
        TooltipIconButton(R.drawable.ic_info, stringResource(R.string.title_details), onDetails)
        TooltipIconButton(R.drawable.ic_delete, stringResource(R.string.action_delete_message), onDelete, colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error))
    }
}
