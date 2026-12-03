@file:OptIn(ExperimentalMaterial3Api::class)

package sh.hnet.messages.ui.conversation

import sh.hnet.messages.share.Shared
import sh.hnet.messages.ui.list.ruleName
import sh.hnet.messages.model.RuleReason
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.ui.blocking.rememberBlockTargets
import sh.hnet.messages.ui.blocking.label
import sh.hnet.messages.ui.components.LocalMessageScope
import androidx.compose.ui.platform.LocalResources
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilledTonalButton
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.messages.R
import sh.hnet.messages.data.ConversationFlags
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Attachment
import sh.hnet.messages.model.AttachmentKind
import sh.hnet.messages.model.Box as MessageBox
import sh.hnet.messages.model.ConversationItem
import sh.hnet.messages.model.MediaPage
import sh.hnet.messages.model.Message
import sh.hnet.messages.model.MmsPacking
import sh.hnet.messages.model.MuteFor
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.Transport
import sh.hnet.messages.notify.ConversationShortcuts
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Access
import sh.hnet.messages.phone.Region
import sh.hnet.messages.ui.components.ConfirmDestructiveDialog
import sh.hnet.messages.ui.components.ConversationAvatar
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.ProblemCard
import sh.hnet.messages.ui.components.TooltipIconButton
import sh.hnet.messages.ui.components.boldNamesResource
import sh.hnet.messages.ui.components.conversationTitle
import sh.hnet.messages.ui.components.dayLabel
import sh.hnet.messages.ui.components.firstName
import sh.hnet.messages.ui.components.formatAddress
import sh.hnet.messages.ui.list.MuteMenu
import sh.hnet.messages.ui.viewer.LocalMediaOrigins
import sh.hnet.messages.ui.viewer.MediaOrigins
import sh.hnet.messages.ui.viewer.ViewerActions
import sh.hnet.messages.ui.viewer.ViewerHost

/**
 * A conversation (SPEC §5.3, §5.4, boards 03–07): the top bar with the participants (opening Details) and Call for a single number, the messages newest at the bottom with their groups and days, older ones read as it scrolls up; the composer for one participant who can be answered (a sender name shows its note instead). A long press starts the selection: its bar and floating toolbar take the top bar's and the composer's places.
 *
 * @param onDelete Deletes messages (keys) with Undo; the shell's snackbar says [String]
 */
@Composable
fun ConversationScreen(model: ConversationViewModel, onBack: () -> Unit, onOpenDetails: () -> Unit, onMessageNumber: (String) -> Unit, onDelete: (Set<String>, String) -> Unit, onOpenSendingSettings: () -> Unit, onSentSeparately: (ConversationViewModel.SeparateResult) -> Unit, onLeave: (String, (() -> Unit)?) -> Unit, onSearch: () -> Unit = {}, onMedia: () -> Unit = {}, onForward: (Shared) -> Unit = {}, at: String? = null, atDetails: Boolean = false, inBubble: Boolean = false) {
    val state by model.state.collectAsStateWithLifecycle()
    val composer by model.composer.collectAsStateWithLifecycle()
    val simState by model.sim.collectAsStateWithLifecycle()
    val stillNoService by model.stillNoService.collectAsStateWithLifecycle()
    val stillMmsWaiting by model.stillMmsWaiting.collectAsStateWithLifecycle()
    val mmsStates by model.mmsStates.collectAsStateWithLifecycle()
    val sendStates by model.mmsSendStates.collectAsStateWithLifecycle()
    val attached by model.attachments.collectAsStateWithLifecycle()
    val adding by model.adding.collectAsStateWithLifecycle()
    val recording by model.recording.collectAsStateWithLifecycle()
    val flags by model.flags.collectAsStateWithLifecycle()
    val archived by model.archived.collectAsStateWithLifecycle()
    val archivedOne = stringResource(R.string.msg_archived, 1)
    val deletedConversation = stringResource(R.string.msg_conversation_deleted)
    val context = LocalContext.current
    val lastFirst = LocalLastFirst.current
    val locale = LocalConfiguration.current.locales[0]
    val snackbars = LocalSnackbars.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(model) {
        model.setVisible(true)
        onPauseOrDispose { model.setVisible(false) }
    }
    // Separate messages gone (SPEC §5.6): nothing of them is here, so back to the list, which says to how many
    val sentSeparatelyNow by rememberUpdatedState(onSentSeparately)
    LaunchedEffect(model) { model.sentSeparately.collect { sentSeparatelyNow(it) } }
    // The selection (SPEC §5.3.6), by key; Back leaves it first
    var selectedKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // Select all: every message, also those read after it was tapped (the rest of the conversation is read for it)
    var allSelected by rememberSaveable { mutableStateOf(false) }
    val messages = remember(state.items) { state.items.filterIsInstance<ConversationItem.Bubble>().associate { it.key to it.message } }
    // Messages gone meanwhile (deleted, here or elsewhere) leave the selection
    val selected = if (allSelected) messages.values.toList() else selectedKeys.mapNotNull { messages[it] }
    val selecting = selected.isNotEmpty()
    val clearSelection = {
        selectedKeys = emptyList()
        allSelected = false
    }
    BackHandler(enabled = selecting) { clearSelection() }
    var details by remember { mutableStateOf<Message?>(null) }
    var askDelete by remember { mutableStateOf<Set<String>?>(null) }
    // The attachment viewer (SPEC §5.7) over the conversation, opened on a picture or video; the bubbles' places for its flight
    val origins = remember { MediaOrigins() }
    /** Retry by hand: an SMS or an MMS, each by its own sender. */
    val retry: (Message) -> Unit = { message -> if (message.transport == Transport.MMS) model.retryMms(message.id) else model.retry(message.id) }

    // Voice notes (SPEC §4.5, §4.6): one player for the screen's notes, paused when the screen goes; the microphone allowed by the SMS role (LOGIKA D4) – taken away in the system's settings, asked for again, and refused said with a way to the app's settings
    val voicePlayer = remember { VoicePlayer(context) }
    DisposableEffect(voicePlayer) { onDispose { voicePlayer.release() } }
    val microphoneOff = stringResource(R.string.msg_microphone_off)
    val recordingFailed = stringResource(R.string.msg_recording_failed)
    val settingsLabel = stringResource(R.string.title_settings)
    val keyboard = LocalSoftwareKeyboardController.current
    val startRecording = {
        keyboard?.hide()
        voicePlayer.pause()
        if (!model.startRecording()) scope.launch { snackbars.showSnackbar(recordingFailed, duration = SnackbarDuration.Short) }
    }
    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startRecording()
        } else {
            scope.launch {
                if (snackbars.showSnackbar(microphoneOff, actionLabel = settingsLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) Access.openAppPage(context)
            }
        }
    }
    // Leaving the app stops a recording and keeps its preview (SPEC §4.5); a note playing pauses
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        model.stopRecording()
        voicePlayer.pause()
    }
    // Leaving the screen inside the app (Details, a number, the top bar) stops a recording too, and keeps it (review: the microphone went on unseen)
    DisposableEffect(model) { onDispose { model.stopRecording() } }
    // Nothing plays while recording
    SideEffect { voicePlayer.locked = recording != null }
    // The screen stays on while recording
    val view = LocalView.current
    DisposableEffect(recording != null) {
        val on = recording != null
        if (on) view.keepScreenOn = true
        onDispose { if (on) view.keepScreenOn = false }
    }
    // The attachment menu (owner, 1 Dec 2026: a FAB menu from Attach over the conversation, over SPEC §4.4's tray); Back or a touch beside it closes it
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    // Selecting takes the composer's place: the menu goes with it
    LaunchedEffect(selecting) { if (selecting) menuOpen = false }
    BackHandler(enabled = menuOpen && !selecting) { menuOpen = false }
    // The system's pickers and the camera app (SPEC §4.4): photos and videos (several), a contact, a file, a picture or a video taken now
    val pickMedia = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MmsPacking.MAX_ATTACHMENTS)) { uris -> model.attach(uris) }
    // Gallery's picker when Gallery is there (owner, 1 Dec 2026: as in the rest of the family), the system's photo picker otherwise
    val pickInGallery = rememberLauncherForActivityResult(PickInGallery()) { uris -> model.attach(uris) }
    val galleryPicks = remember { PickInGallery.offered(context) }
    val pickContact = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri -> uri?.let(model::attachContact) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { model.attach(listOf(it)) } }
    var capture by rememberSaveable { mutableStateOf<Uri?>(null) }
    // The camera app's original (with its EXIF, maybe a location) goes once its copy is prepared (review)
    val takePicture = rememberLauncherForActivityResult(CapturePicture()) { ok ->
        capture?.let { uri -> if (ok) model.attach(listOf(uri), "image/jpeg") { Capture.delete(context, uri) } else Capture.delete(context, uri) }
        capture = null
    }
    val takeVideo = rememberLauncherForActivityResult(CaptureVideoWithLimit()) { ok ->
        capture?.let { uri -> if (ok) model.attach(listOf(uri), "video/mp4") { Capture.delete(context, uri) } else Capture.delete(context, uri) }
        capture = null
    }
    val canTakePicture = remember { Capture.offered(context, MediaStore.ACTION_IMAGE_CAPTURE) }
    val canTakeVideo = remember { Capture.offered(context, MediaStore.ACTION_VIDEO_CAPTURE) }
    val unreadable = stringResource(R.string.msg_attachment_unreadable)
    val tooMany = stringResource(R.string.msg_too_many_attachments, MmsPacking.MAX_ATTACHMENTS)
    val notSaved = stringResource(R.string.msg_mms_not_saved)
    val timePassed = stringResource(R.string.msg_time_passed)
    val scheduledCancelled = stringResource(R.string.msg_scheduled_cancelled)
    val undoLabel = stringResource(R.string.button_undo)
    val scheduleAt by model.scheduleAt.collectAsStateWithLifecycle()
    // The chosen time outlives the process with the screen's saved state (the composer's text comes back from the draft; review)
    var savedScheduleAt by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { savedScheduleAt?.let { at -> if (model.scheduleAt.value == null && at > System.currentTimeMillis()) model.scheduleAt.value = at } }
    LaunchedEffect(scheduleAt) { savedScheduleAt = scheduleAt }
    val scheduledHere by model.scheduled.collectAsStateWithLifecycle()
    val canSchedule by model.canSchedule.collectAsStateWithLifecycle()
    val tooLargeSaid = composer.tooLarge?.let { large ->
        val limit = Formatter.formatShortFileSize(context, composer.limits.budget)
        stringResource(if (large.kind == AttachmentKind.VIDEO) R.string.msg_video_too_large else R.string.msg_file_too_large, limit)
    }
    val tooLargeNow by rememberUpdatedState(tooLargeSaid)
    LaunchedEffect(model) {
        model.notes.collect { note ->
            val text = when (note) {
                ComposerNote.UNREADABLE -> unreadable
                ComposerNote.TOO_LARGE -> tooLargeNow ?: return@collect
                ComposerNote.TOO_MANY -> tooMany
                ComposerNote.NOT_SAVED -> notSaved
                ComposerNote.TIME_PASSED -> timePassed
            }
            snackbars.currentSnackbarData?.dismiss()
            snackbars.showSnackbar(text, duration = SnackbarDuration.Short)
        }
    }
    val focusManager = LocalFocusManager.current
    var viewing by remember { mutableStateOf<MediaPage?>(null) }
    // The viewer's Details and Show in conversation: their message, read in full when it is older than the pages shown
    var detailsKey by remember { mutableStateOf<String?>(null) }
    // Whether the system lets this conversation bubble now: read on every return (the user sets it in the system's settings)
    var bubbleAllowed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        bubbleAllowed = !inBubble && MessageNotifications.canBubble(context, model.threadNow())
        onPauseOrDispose { }
    }
    // The Reactions sheet's message (SPEC §5.3.5)
    var reactionsOf by remember { mutableStateOf<String?>(null) }
    var jump by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    // Opened at a search result (SPEC §5.9): the list goes to that message once read, and it pulses once (its bubble in the selected color for a moment)
    var pulse by remember { mutableStateOf<String?>(null) }
    var openedAt by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(at, state.loaded) {
        if (at == null || !state.loaded || openedAt) return@LaunchedEffect
        openedAt = true
        // The pulse once the list is there (review: an older message's whole read used it up)
        // Opened for the message's details (the viewer's Details on Media and files): its sheet once it is read
        if (atDetails) detailsKey = at
        jump = at to {
            pulse = state.reactionTargets[at] ?: at
            scope.launch {
                delay(PULSE_MS)
                pulse = null
            }
        }
    }
    LaunchedEffect(detailsKey, messages) {
        val key = detailsKey ?: return@LaunchedEffect
        val message = messages[key]
        if (message != null) {
            details = message
            detailsKey = null
        } else if (state.more) {
            model.loadAll()
        } else {
            // Gone meanwhile
            detailsKey = null
        }
    }

    val single = state.addresses.singleOrNull()
    val title = conversationTitle(context, state.addresses, state.people, lastFirst)
    // Block (SPEC §5.11): a one-to-one conversation's number or sender name; the system's list says whether it is blocked
    val blockTargets = rememberBlockTargets(listOfNotNull(single))
    val resources = LocalResources.current
    val messageScope = LocalMessageScope.current
    val app = context.applicationContext as MessagesApplication
    val block: () -> Unit = { blockTargets?.toggle(app.blocked, resources, snackbars, messageScope) }
    // The unknown number's card (SPEC §5.3.8): a number – not a sender name or short code – that isn't a contact (known only with the contacts readable) nor blocked
    val unknown = single != null && Addresses.kind(single) == AddressKind.NUMBER && state.people[single] == null && blockTargets?.allBlocked == false && Access.contactsGranted(context) && flags?.caught != true
    val subtitle = when {
        state.group -> stringResource(R.string.label_people_count, state.addresses.size)
        single != null && Addresses.kind(single) == AddressKind.NAME -> stringResource(R.string.label_cant_reply)
        // Parsed once per number, not on every keystroke (the screen recomposes with the composer; review)
        single != null && state.people[single] == null && Addresses.kind(single) == AddressKind.NUMBER -> remember(single, locale) {
            val region = Region.of(context)
            if (PhoneNumbers.isForeign(single, region)) PhoneNumbers.countryName(single, region, locale) else null
        }
        else -> null
    }
    val noApp = stringResource(R.string.msg_no_app_for_link)
    val deletedOne = stringResource(R.string.msg_message_deleted)
    val deletedMany = stringResource(R.string.msg_messages_deleted)
    val copy: (List<Message>) -> Unit = { chosen ->
        // No snackbar: the system shows its own confirmation of a copy
        scope.launch { clipboard.setClipEntry(ClipEntry(copyClip(joinedText(chosen)))) }
    }
    val delete: (Set<String>) -> Unit = { keys ->
        // A message's reactions go with it: left alone they would show as their texts ("Liked “…”")
        // Every reaction message taken for it, replaced ones and removals too (review)
        val withReactions = keys + keys.flatMap { key -> state.consumed[key].orEmpty() }
        onDelete(withReactions, if (keys.size == 1) deletedOne else deletedMany.format(keys.size))
    }
    // The messages' list here, so the top bar can follow it: older messages above the view give the bar its scrolled color from the start (owner, 1 Dec 2026: a conversation opened at its newest – the list's start, as it is drawn from the bottom – showed the bar unscrolled until scrolled to the top and back, as M3's scroll behavior learns only from scrolling)
    val list = rememberLazyListState()
    val olderAbove by remember { derivedStateOf { list.canScrollForward } }
    val barColor by animateColorAsState(
        if (olderAbove) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "barColor",
    )
    val imeInsets = WindowInsets.ime
    val navigationInsets = WindowInsets.navigationBars
    val full = attached.size + adding >= MmsPacking.MAX_ATTACHMENTS
    val attachItems = listOfNotNull(
        AttachItem(R.drawable.ic_photo_library, R.string.tray_photos) {
            menuOpen = false
            if (galleryPicks && runCatching { pickInGallery.launch(MmsPacking.MAX_ATTACHMENTS - attached.size - adding) }.isSuccess) return@AttachItem
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        },
        if (!canTakePicture) null else AttachItem(R.drawable.ic_photo_camera, R.string.tray_camera) {
            menuOpen = false
            Capture.file(context, "jpg")?.let { uri ->
                capture = uri
                runCatching { takePicture.launch(uri) }
            }
        },
        if (!canTakeVideo) null else AttachItem(R.drawable.ic_videocam, R.string.tray_video) {
            menuOpen = false
            Capture.file(context, "mp4")?.let { uri ->
                capture = uri
                runCatching { takeVideo.launch(uri to composer.limits.budget) }
            }
        },
        AttachItem(R.drawable.ic_contact_page, R.string.tray_contact) {
            menuOpen = false
            runCatching { pickContact.launch(null) }
        },
        AttachItem(R.drawable.ic_attach_file, R.string.tray_file) {
            menuOpen = false
            runCatching { pickFile.launch(arrayOf("*/*")) }
        },
    )
    CompositionLocalProvider(LocalMediaOrigins provides origins, LocalVoicePlayer provides voicePlayer) {
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            // The composer rides above the keyboard; without it, above the navigation bar
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom)),
    ) {
        if (selecting) {
            SelectionBar(
                selected.size,
                allSelected,
                onClose = { clearSelection() },
                onSelectAll = {
                    if (allSelected) {
                        clearSelection()
                    } else {
                        allSelected = true
                        model.loadAll()
                    }
                },
            )
        } else {
            TopAppBar(
                // In a bubble (SPEC §5.12): Open in the app instead of Back – the other pages are the app's
                navigationIcon = {
                    if (inBubble) TooltipIconButton(R.drawable.ic_open_in_new, stringResource(R.string.content_description_open_in_app), onBack)
                    else TooltipIconButton(R.drawable.ic_arrow_back, stringResource(R.string.content_description_back), onBack)
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.clickable(enabled = state.loaded, onClick = onOpenDetails),
                    ) {
                        ConversationAvatar(state.addresses, state.people, 40.dp)
                        val barSim = simState.takeIf { state.canWrite && it.shown }
                        // The SIM part's touch reaches 8 dp above and below its line; the line comes as much closer to the name, so nothing moves
                        Column(verticalArrangement = if (barSim != null) Arrangement.spacedBy(-SIM_TOUCH_REACH) else Arrangement.Top) {
                            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                            // The SIM follows what the line says, after a comma (SPEC-sim-and-composer §3); a sender name has no SIM part. A SIM put in or taken out crossfades the line
                            val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                            AnimatedContent(barSim != null, transitionSpec = { (fadeIn(effects) togetherWith fadeOut(effects)).using(null) }, label = "secondLine") { withSim ->
                                SecondLine(subtitle, if (withSim) barSim else null, onChooseSim = model::chooseSim, onOpenDefaultSim = onOpenSendingSettings)
                            }
                        }
                    }
                },
                actions = {
                    if (single != null && Addresses.canCall(single)) {
                        TooltipIconButton(R.drawable.ic_call, stringResource(R.string.button_call), {
                            if (!Intents.dial(context, single)) scope.launch { snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) }
                        })
                    }
                    if (state.loaded) {
                        ConversationMenu(
                            flags = flags,
                            archived = archived,
                            onDetails = onOpenDetails,
                            onSearch = onSearch,
                            onMedia = onMedia,
                            onArchive = { on ->
                                val undoArchive = model.archive(on)
                                // Archived, it leaves the list: back there, with Undo (SPEC §5.10)
                                if (on) onLeave(archivedOne, undoArchive)
                            },
                            onMute = model::mute,
                            onNotifications = { runCatching { context.startActivity(conversationNotificationSettings(context, model.threadNow())) } },
                            // Show as bubble: at once when the system lets this conversation bubble, else its settings – the app's bubbles off, or this conversation not chosen
                            // Show as bubble only where it works at once (owner, 2 Dec 2026): otherwise a conversation becomes a bubble the Android way, by the bubble button of its notification
                            onBubble = if (inBubble || !bubbleAllowed || !state.canWrite || flags?.caught == true) null else ({
                                val thread = model.threadNow()
                                scope.launch {
                                    model.showAsBubble()
                                    // The system may still not bubble it (a conversation set not to, a device without bubbles): seen after a moment, then the conversation's settings instead of a hidden notification (review)
                                    delay(BUBBLE_CHECK_MS)
                                    if (!MessageNotifications.bubbled(context, thread)) {
                                        MessageNotifications.cancelConversation(context, thread, keepBubble = false)
                                        runCatching { context.startActivity(conversationNotificationSettings(context, thread)) }
                                    }
                                }
                            }),
                            block = blockTargets?.label(),
                            onBlock = block,
                            onDelete = {
                                onLeave("", null)
                                onDelete(setOf(model.deleteKey()), deletedConversation)
                            },
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = barColor, scrolledContainerColor = barColor),
            )
        }
        // Caught by a rule (SPEC §5.11): the family's card at the top with the rule and Not spam, which moves it to the list (Undo in a snackbar)
        flags?.caughtBy?.let { caughtBy ->
            val movedSaid = stringResource(R.string.msg_moved_to_conversations)
            val undoLabel = stringResource(R.string.button_undo)
            ProblemCard(
                R.drawable.ic_block,
                stringResource(R.string.title_caught_by_rule),
                ruleName(RuleReason.decode(caughtBy)).replaceFirstChar { it.titlecase(locale) },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                action = stringResource(R.string.button_not_spam),
                onAction = {
                    val undo = model.notSpam()
                    messageScope.launch {
                        snackbars.currentSnackbarData?.dismiss()
                        if (snackbars.showSnackbar(movedSaid, actionLabel = undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
                    }
                },
            )
        }
        // The conversation's SIM is off or gone (SPEC-sim-and-composer §9, board 19): the family's card, once, at the top
        simState.gone?.takeIf { state.canWrite }?.let { gone ->
            ProblemCard(
                R.drawable.ic_sim_card,
                stringResource(R.string.title_sim_off, gone),
                simState.current?.let { stringResource(R.string.msg_sim_now, it.name) } ?: stringResource(R.string.msg_sim_choose),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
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

                val noAppForFile = stringResource(R.string.msg_no_app_for_file)
                val mmsActions = remember(mmsStates, sendStates, selecting, noAppForFile, context) {
                    val opened: (Boolean) -> Unit = { ok -> if (!ok) scope.launch { snackbars.showSnackbar(noAppForFile, duration = SnackbarDuration.Short) } }
                    // Copied off the main thread, the other app started on it from this activity
                    val open: (Attachment) -> Unit = { attachment -> scope.launch { opened(Attachments.open(context, attachment)) } }
                    MmsBubbleActions(
                        states = mmsStates,
                        sendStates = sendStates,
                        selecting = selecting,
                        download = model::downloadMms,
                        open = open,
                        view = { message, attachment ->
                            // The keyboard goes: it would stay over the viewer, and Back would only close it
                            focusManager.clearFocus()
                            // Not while recording: a video's sound would go into the note (review)
                            if (recording == null) viewing = MediaPage(attachment.id, message.id, message.key, message.date, message.own, message.sender, attachment.contentType, attachment.kind == AttachmentKind.VIDEO, attachment.name)
                        },
                        // The vCard handed to Contacts, which offers to add it
                        addContact = open,
                        openContact = { uri -> opened(Intents.openContact(context, uri)) },
                    )
                }
                CompositionLocalProvider(LocalMms provides mmsActions) {
                Messages(
                    list,
                    state,
                    bubbleWidth,
                    selected.mapTo(HashSet()) { it.key } + listOfNotNull(pulse),
                    stillNoService,
                    stillMmsWaiting,
                    onMoreNeeded = model::loadMore,
                    jumpTo = jump?.first,
                    onJumpNeedsAll = model::loadAll,
                    onJumped = {
                        jump?.second?.invoke()
                        jump = null
                    },
                    onMessageNumber = onMessageNumber,
                    onReactions = { key -> reactionsOf = key },
                    scheduled = scheduledHere,
                    onScheduledEdit = model::editScheduled,
                    onScheduledSendNow = model::sendScheduledNow,
                    onScheduledCancel = { id ->
                        messageScope.launch {
                            val undo = model.cancelScheduled(id) ?: return@launch
                            snackbars.currentSnackbarData?.dismiss()
                            if (snackbars.showSnackbar(scheduledCancelled, actionLabel = undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
                        }
                    },
                    top = if (unknown) {
                        { UnknownNumberCard(onBlock = block, onAddContact = { if (!Intents.addContact(context, single)) scope.launch { snackbars.showSnackbar(noApp, duration = SnackbarDuration.Short) } }) }
                    } else {
                        null
                    },
                    onTap = { message ->
                        when {
                            selecting -> {
                                // Out of Select all: the others stay selected
                                if (allSelected) {
                                    selectedKeys = messages.keys.toList() - message.key
                                    allSelected = false
                                } else {
                                    selectedKeys = if (message.key in selectedKeys) selectedKeys - message.key else selectedKeys + message.key
                                }
                                false
                            }
                            // A failed SMS goes again with a tap (SPEC §5.3.4)
                            // A waiting one goes at once rather than at its next try
                            (message.box == MessageBox.FAILED || message.box == MessageBox.QUEUED) && message.transport == Transport.SMS -> {
                                model.retry(message.id)
                                false
                            }
                            // A failed MMS too, and one waiting for mobile data (as a waiting SMS)
                            message.transport == Transport.MMS && message.retryable(sendStates[message.id]) -> {
                                model.retryMms(message.id)
                                false
                            }
                            else -> true
                        }
                    },
                    // Not while recording: the selection would take the recorder's place, its Stop and Delete with it (review)
                    onLongPress = { message -> if (recording == null && !allSelected && message.key !in selectedKeys) selectedKeys = selectedKeys + message.key },
                )
                }
            }
        }
        when {
            selecting -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                SelectionToolbar(
                    selected,
                    sendStates,
                    onCopy = {
                        copy(selected)
                        clearSelection()
                    },
                    onForward = {
                        selected.singleOrNull()?.let { onForward(forwarded(it)) }
                        clearSelection()
                    },
                    onCopyCode = { code ->
                        scope.launch { clipboard.setClipEntry(ClipEntry(codeClip(code))) }
                        clearSelection()
                    },
                    onShare = {
                        shareText(context, joinedText(selected))
                        clearSelection()
                    },
                    onDetails = { details = selected.singleOrNull() },
                    onRetry = {
                        selected.singleOrNull()?.let(retry)
                        clearSelection()
                    },
                    onDelete = {
                        val keys = selected.map { it.key }.toSet()
                        // One goes at once with Undo; several are asked first (SPEC §5.3.6)
                        if (keys.size == 1) {
                            delete(keys)
                            clearSelection()
                        } else {
                            askDelete = keys
                        }
                    },
                )
            }
            single != null && Addresses.kind(single) == AddressKind.NAME -> CantReplyNote(title)
            state.canWrite -> {
                Composer(
                    model.field, composer, simState,
                    attachments = attached,
                    adding = adding,
                    subject = model.subject,
                    onFieldFocused = { menuOpen = false },
                    onRemoveAttachment = model::removeAttachment,
                    onKeyboardImages = { uris -> model.attach(uris) },
                    recording = recording,
                    onMic = {
                        menuOpen = false
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording() else askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onStopRecording = model::stopRecording,
                    onDeleteVoice = {
                        if (recording != null) model.cancelRecording() else voicePreview(attached, model.field, model.subject)?.let(model::removeAttachment)
                    },
                    onSend = {
                        menuOpen = false
                        model.send()
                    },
                    onChooseSim = model::chooseSim,
                    onDismissSimAsk = model::dismissSimAsk,
                    scheduleAt = scheduleAt,
                    canSchedule = canSchedule,
                    onSchedule = { model.scheduleAt.value = it },
                    onClearSchedule = { model.scheduleAt.value = null },
                    onPastTime = { scope.launch { snackbars.showSnackbar(timePassed, duration = SnackbarDuration.Short) } },
                )
            }
        }
    }
    // The attachment menu over the conversation, its button on Attach's place in the composer's row: the menu's own 16 dp at the start and under its button taken off the composer's 12 dp, above the keyboard or the navigation bar as the composer
    // Not while a voice note is recorded or waits: Delete has Attach's place then
    val voiceMode = recording != null || voicePreview(attached, model.field, model.subject) != null
    LaunchedEffect(voiceMode) { if (voiceMode) menuOpen = false }
    if (state.canWrite && !selecting && !voiceMode) {
        if (menuOpen) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { menuOpen = false } })
        AttachMenu(
            open = menuOpen,
            items = attachItems,
            enabled = !full,
            onToggle = {
                // The keyboard stays: the menu opens over the conversation
                menuOpen = !menuOpen
            },
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val reserve = maxOf(imeInsets.getBottom(this), navigationInsets.getBottom(this))
                val x = (COMPOSER_INSET - FAB_MENU_INSET).roundToPx()
                val below = reserve + (COMPOSER_INSET - FAB_MENU_INSET).roundToPx()
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(x, constraints.maxHeight - below - placeable.height) }
            },
        )
    }
    viewing?.let { start ->
        val media by model.media.collectAsStateWithLifecycle()
        val you = stringResource(R.string.label_you)
        val actions = remember(state.addresses, state.people, lastFirst, you) {
            ViewerActions(
                nameOf = { page ->
                    val address = if (page.own) null else page.sender ?: state.addresses.singleOrNull()
                    when {
                        page.own -> you
                        address == null -> title
                        else -> state.people[address]?.shownName(lastFirst) ?: formatAddress(context, address)
                    }
                },
                showInConversation = { page, ready -> jump = page.messageKey to ready },
                details = { page -> detailsKey = page.messageKey },
                delete = { page -> delete(setOf(page.messageKey)) },
                messageScope = scope,
            )
        }
        ViewerHost(start, media, actions, onClose = {
            viewing = null
            // A jump or details still waiting for their message (read in full) go with the viewer
            jump = null
            detailsKey = null
        })
    }
    }
    }

    // Gone meanwhile (the message or its reactions deleted): closed
    LaunchedEffect(reactionsOf, state.reactions) { if (reactionsOf != null && state.reactions[reactionsOf].isNullOrEmpty()) reactionsOf = null }
    reactionsOf?.let { key -> state.reactions[key]?.takeIf { it.isNotEmpty() }?.let { list -> ReactionsSheet(list, state.people, lastFirst, onDismiss = { reactionsOf = null }) } }
    details?.let { message ->
        MessageDetailsSheet(
            message,
            state.addresses,
            state.people,
            simState.sims,
            sendStates[message.id],
            meta = model::meta,
            onRetry = {
                retry(message)
                details = null
                clearSelection()
            },
            onCopy = {
                copy(listOf(message))
                details = null
            },
            onDismiss = { details = null },
        )
    }
    askDelete?.let { keys ->
        ConfirmDestructiveDialog(
            R.drawable.ic_delete,
            stringResource(R.string.title_delete_messages, keys.size),
            AnnotatedString(stringResource(R.string.msg_delete_messages)),
            stringResource(R.string.button_delete),
            onConfirm = {
                delete(keys)
                askDelete = null
                clearSelection()
            },
            onDismiss = { askDelete = null },
        )
    }
}

/**
 * @param onTap A bubble tapped: returns true when it should show its own meta line (not in the selection, nothing else to do)
 */
@Composable
private fun Messages(
    list: LazyListState,
    state: ConversationState,
    bubbleWidth: Dp,
    selected: Set<String>,
    stillNoService: Set<Long>,
    stillMmsWaiting: Set<Long>,
    onMoreNeeded: () -> Unit,
    jumpTo: String?,
    onJumpNeedsAll: () -> Unit,
    onJumped: () -> Unit,
    onMessageNumber: (String) -> Unit,
    onTap: (Message) -> Boolean,
    onLongPress: (Message) -> Unit,
    top: (@Composable () -> Unit)? = null,
    onReactions: (String) -> Unit = {},
    scheduled: List<sh.hnet.messages.data.Scheduled> = emptyList(),
    onScheduledEdit: (Long) -> Unit = {},
    onScheduledSendNow: (Long) -> Unit = {},
    onScheduledCancel: (Long) -> Unit = {},
) {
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
    // A message of one's own just sent: the list goes back to the newest, where it shows
    val newest = rows.firstOrNull { it is ConversationItem.Bubble }?.key
    LaunchedEffect(newest) {
        val message = (rows.firstOrNull { it is ConversationItem.Bubble } as? ConversationItem.Bubble)?.message
        if (message != null && message.own && list.firstVisibleItemIndex <= 2) list.animateScrollToItem(0)
    }
    // The bubble tapped last shows its own meta line for 4 s (SPEC §4.1)
    var revealed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(revealed) {
        if (revealed != null) {
            delay(4_000)
            revealed = null
        }
    }
    // The viewer's Show in conversation: the list goes to the message (all of it read first when it is older than the pages shown), shows its meta line, and once laid out there the viewer flies back into it
    LaunchedEffect(jumpTo, rows) {
        // A reaction (a search result) opens the message it is on
        val key = jumpTo?.let { state.reactionTargets[it] ?: it } ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.key == key }
        if (index < 0) {
            // Gone meanwhile: the viewer just closes
            if (state.more) onJumpNeedsAll() else onJumped()
            return@LaunchedEffect
        }
        // The list's first item is the spacer above the composer: the message's row is one further, laid at the list's bottom edge
        // The scheduled bubbles lie between the spacer and the newest message (review)
        list.scrollToItem(index + 1 + scheduled.size)
        revealed = key
        // Two frames: the list lays the bubble out in the first, and its picture tells its place on screen once placed
        repeat(2) { withFrameNanos { } }
        onJumped()
    }
    LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize()) {
        // 16 dp between the last meta line and the composer (SPEC-sim-and-composer §8): 12 here and the composer's own 4 (the badge's room)
        item(key = "end", contentType = "end") { Spacer(Modifier.size(12.dp)) }
        // Scheduled messages after the newest one, the soonest nearest to it (SPEC §5.13); the list is drawn from the bottom
        items(scheduled.asReversed(), key = { "scheduled:${it.id}" }, contentType = { "scheduled" }) { entry ->
            ScheduledBubble(entry, bubbleWidth, onEdit = { onScheduledEdit(entry.id) }, onSendNow = { onScheduledSendNow(entry.id) }, onCancel = { onScheduledCancel(entry.id) })
        }
        items(rows, key = { it.key }, contentType = { when (it) { is ConversationItem.Day -> "day"; is ConversationItem.SimChange -> "sim"; is ConversationItem.Bubble -> "bubble" } }) { item ->
            when (item) {
                is ConversationItem.Day -> DaySeparator(item)
                is ConversationItem.SimChange -> SimSeparator(state.simNames[item.subId] ?: stringResource(R.string.label_sim), item.afterDay)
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
                        selected = item.key in selected,
                        stillWaiting = if (item.message.transport == Transport.SMS) item.message.id in stillNoService else item.message.id in stillMmsWaiting,
                        onTap = { if (onTap(item.message)) revealed = item.key },
                        onLongPress = { onLongPress(item.message) },
                        onMessageNumber = onMessageNumber,
                        modifier = Modifier.animateItem(),
                        reactions = state.reactions[item.key].orEmpty(),
                        onReactions = { onReactions(item.key) },
                    )
                }
            }
        }
        // Above the oldest message, scrolling with them (SPEC §5.3.8), once the whole conversation is read: its true start
        if (top != null && !state.more) item(key = "top", contentType = "top") { top() }
    }
}

/**
 * A number not in the contacts (SPEC §5.3.8, board 09): the family's card (as [ProblemCard]: surfaceContainerHigh, 24 dp corners, the icon in primary) with "This number isn't in your contacts", outlined Block and tonal Add to contacts. Gone once the number is a contact or blocked.
 */
@Composable
private fun UnknownNumberCard(onBlock: () -> Unit, onAddContact: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_person_add), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                Text(stringResource(R.string.msg_unknown_number), style = MaterialTheme.typography.titleMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.End)) {
                OutlinedButton(onClick = onBlock) { Text(stringResource(R.string.button_block)) }
                FilledTonalButton(onClick = onAddContact) { Text(stringResource(R.string.label_add_contact)) }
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

/** Where the SIM changes between two messages (SPEC-sim-and-composer §6): the newer one's SIM, centred, as quiet as a day separator. */
@Composable
private fun SimSeparator(name: String, afterDay: Boolean) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = if (afterDay) 0.dp else 16.dp, bottom = 4.dp),
    ) {
        Icon(painterResource(R.drawable.ic_sim_card), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The top bar's second line (SPEC-sim-and-composer §3): what the line says (a country, a group's size, "Can't reply") and, with two SIMs, the SIM part after a comma – `sim_card`, the SIM's name, a drop-down mark – its own click target opening the SIM menu under it; it never shrinks, the first part is cut first. No SIM chosen yet: "Choose SIM ▾" in `primary` as the whole line. The SIM's name crossfades when it changes.
 */
@Composable
private fun SecondLine(first: String?, sim: SimState?, onChooseSim: (Sim) -> Unit, onOpenDefaultSim: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (sim == null) {
        first?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        return
    }
    var open by remember { mutableStateOf(false) }
    val current = sim.current
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val said = current?.let { stringResource(R.string.content_description_sim, it.name) } ?: stringResource(R.string.label_choose_sim)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (current != null && first != null) {
            Text(first, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        }
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClickLabel = said) { open = true }
                    .padding(vertical = SIM_TOUCH_REACH)
                    .semantics(mergeDescendants = true) { contentDescription = said },
            ) {
                if (current != null && first != null) Text(", ", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                val tint = if (current == null) colors.primary else colors.onSurfaceVariant
                Icon(painterResource(R.drawable.ic_sim_card), contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                AnimatedContent(
                    targetState = current?.let { shortSimName(it, sim.sims) } ?: stringResource(R.string.label_choose_sim),
                    // Its width follows at once: nothing animates a size (SPEC-sim-and-composer §2)
                    transitionSpec = { (fadeIn(effects) togetherWith fadeOut(effects)).using(null) },
                    label = "sim",
                ) { name ->
                    Text(
                        name,
                        style = MaterialTheme.typography.labelMedium,
                        color = tint,
                        fontWeight = if (current == null) FontWeight.Medium else null,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 2.dp),
                    )
                }
                Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            }
            SimMenu(
                expanded = open,
                sim = sim,
                onChoose = {
                    open = false
                    onChooseSim(it)
                },
                onOpenDefault = {
                    open = false
                    onOpenDefaultSim()
                },
                onDismiss = { open = false },
            )
        }
    }
}

/** How far the top bar's SIM part takes touches above and below its line (the bar's 64 dp hold it). */
private val SIM_TOUCH_REACH = 8.dp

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

/** The composer's distance from the start and the bottom ([Composer]'s padding). */
private val COMPOSER_INSET = 12.dp

/** M3's FAB menu keeps 16 dp at its start and under its button (`FloatingActionButtonMenu`). */
private val FAB_MENU_INSET = 16.dp

/**
 * The conversation's menu (SPEC §5.3.1, board 03), in the family's groups: Details; Archive or Unarchive, Mute (its times) or Unmute, Notification settings (the system's page for this conversation); Delete conversation in the error color. Search in this conversation and Media and files join with their parts, Block with blocking.
 */
@Composable
private fun ConversationMenu(flags: ConversationFlags?, archived: Boolean, onDetails: () -> Unit, onSearch: () -> Unit, onMedia: () -> Unit, onArchive: (Boolean) -> Unit, onMute: (MuteFor?) -> Unit, onNotifications: () -> Unit, onBubble: (() -> Unit)?, block: Int?, onBlock: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var muting by remember { mutableStateOf(false) }
    val muted = flags?.muted() == true
    class Item(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val error: Boolean = false, val action: () -> Unit)
    val groups = listOf(
        listOf(Item(R.drawable.ic_info, R.string.title_details, action = onDetails), Item(R.drawable.ic_search, R.string.menu_search_conversation, action = onSearch), Item(R.drawable.ic_photo_library, R.string.menu_media, action = onMedia)),
        listOfNotNull(
            Item(if (archived) R.drawable.ic_unarchive else R.drawable.ic_archive, if (archived) R.string.tooltip_unarchive else R.string.tooltip_archive) { onArchive(!archived) },
            Item(if (muted) R.drawable.ic_notifications else R.drawable.ic_notifications_off, if (muted) R.string.tooltip_unmute else R.string.tooltip_mute) { if (muted) onMute(null) else muting = true },
            Item(R.drawable.ic_open_in_new, R.string.label_notifications, action = onNotifications),
            onBubble?.let { Item(R.drawable.ic_bubble, R.string.menu_show_as_bubble, action = it) },
        ),
        // Block or Unblock, then Delete in the error color (as Dialer's details)
        listOfNotNull(block?.let { Item(R.drawable.ic_block, it, action = onBlock) }, Item(R.drawable.ic_delete, R.string.menu_delete_conversation, error = true, action = onDelete)),
    )
    Box {
        TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.content_description_more), { open = true })
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            groups.forEachIndexed { groupIndex, items ->
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(groupIndex, groups.size)) {
                    items.forEachIndexed { index, item ->
                        val color = if (item.error) MaterialTheme.colorScheme.error else Color.Unspecified
                        DropdownMenuItem(
                            text = { Text(stringResource(item.label), maxLines = 1, overflow = TextOverflow.Ellipsis, color = color) },
                            leadingIcon = { Icon(painterResource(item.icon), contentDescription = null, tint = if (item.error) MaterialTheme.colorScheme.error else LocalContentColor.current, modifier = Modifier.size(20.dp)) },
                            shape = MenuDefaults.itemShape(index, items.size).shape,
                            onClick = {
                                open = false
                                item.action()
                            },
                        )
                    }
                }
                if (groupIndex < groups.lastIndex) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            }
        }
        MuteMenu(expanded = muting, onDismiss = { muting = false }, onChoose = { time ->
            muting = false
            onMute(time)
        })
    }
}

/** The system's notification settings for this conversation (SPEC §5.3.1): the messages channel, narrowed to the conversation's shortcut. */
fun conversationNotificationSettings(context: android.content.Context, threadId: Long): Intent =
    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, MessageNotifications.CHANNEL_MESSAGES)
        .putExtra(Settings.EXTRA_CONVERSATION_ID, ConversationShortcuts.id(threadId))

/** How long a message opened from a search shows in the selected color. */
private const val PULSE_MS = 600L

/** How long after Show as bubble the system has shown it, if it does. */
private const val BUBBLE_CHECK_MS = 1_500L
