@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.messages.ui

import sh.hnet.messages.ui.settings.BackupScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import sh.hnet.messages.ui.settings.NotificationsScreen
import sh.hnet.messages.ui.list.ScheduledScreen
import sh.hnet.messages.MainActivity
import sh.hnet.messages.ui.components.rememberDeleteWithUndo
import sh.hnet.messages.data.DeleteQueue
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.model.Addresses
import android.os.SystemClock
import sh.hnet.messages.ui.share.ShareScreen
import sh.hnet.messages.share.Shared
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.DisplaySettings
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.about.WhatsNew
import sh.hnet.messages.phone.Access
import sh.hnet.messages.ui.components.LocalAvatarColors
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalSnackbarLift
import sh.hnet.messages.ui.components.LocalSnackbarRaise
import sh.hnet.messages.ui.components.LocalMessageScope
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.conversation.ConversationScreen
import sh.hnet.messages.ui.conversation.ConversationViewModel
import sh.hnet.messages.ui.blocking.BlockedNumbersScreen
import sh.hnet.messages.ui.blocking.BlockingScreen
import sh.hnet.messages.ui.blocking.PrefixesScreen
import sh.hnet.messages.ui.blocking.WordsScreen
import sh.hnet.messages.ui.conversation.DetailsScreen
import sh.hnet.messages.ui.conversation.MediaScreen
import sh.hnet.messages.ui.list.ArchiveScreen
import sh.hnet.messages.ui.list.BlockedScreen
import sh.hnet.messages.ui.search.SearchScreen
import sh.hnet.messages.ui.list.ConversationListScreen
import sh.hnet.messages.ui.newconversation.NewConversationScreen
import sh.hnet.messages.ui.newconversation.NewConversationViewModel
import sh.hnet.messages.ui.settings.AboutScreen
import sh.hnet.messages.ui.settings.AppLicenseScreen
import sh.hnet.messages.ui.settings.AppearanceScreen
import sh.hnet.messages.ui.settings.LanguageScreen
import sh.hnet.messages.ui.settings.LicensesScreen
import sh.hnet.messages.ui.settings.MmsScreen
import sh.hnet.messages.ui.settings.ResetScreen
import sh.hnet.messages.ui.settings.SendingScreen
import sh.hnet.messages.ui.settings.SettingsRootScreen
import sh.hnet.messages.ui.settings.WhatsNewScreen
import sh.hnet.messages.ui.welcome.WizardScreen

/**
 * The app's shell: the first-run wizard until it is done, then one back stack with the conversation list at its root and conversations, details and Settings over it; snackbars. A conversation an intent asked for ([request]) opens over the list, so Back returns to the list, not to the other app (SPEC §3.1).
 */
@Composable
fun MessagesApp(request: OpenRequest?) {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val stack = rememberNavBackStack(Screen.Home)
    val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    val scope = rememberCoroutineScope()
    val display by app.preferences.display.collectAsStateWithLifecycle(DisplaySettings())
    val snackbars = remember { SnackbarHostState() }
    // A showing snackbar's height, which a page's FAB rises by (the family's decision, as Calendar)
    val density = LocalDensity.current
    var snackbarHeight by remember { mutableStateOf(0.dp) }
    val snackbarLift = if (snackbars.currentSnackbarData != null) snackbarHeight else 0.dp
    val snackbarRaise = remember { mutableStateOf(0.dp) }

    // The first run: the wizard instead of the app until it is done
    var wizard by rememberSaveable { mutableStateOf(!Access.wizardDone(app)) }

    // A conversation asked for from outside: its thread found (or made, for addresses without one) off the main thread, then opened over the list
    var handled by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(request, wizard) {
        val current = request ?: return@LaunchedEffect
        if (wizard || current.id == handled) return@LaunchedEffect
        handled = current.id
        val share = current.share
        if (share != null) {
            // Direct share: straight to its conversation, only when that can take it now – else "Send to" over the list (SPEC §5.16), as a share without a conversation
            val direct = current.threadId?.takeIf { thread -> withContext(Dispatchers.IO) { canTakeShare(app, thread) } }
            if (direct == null) {
                while (stack.size > 1) stack.removeAt(stack.lastIndex)
                stack.add(Screen.ShareTo(share))
            } else {
                val token = current.id
                app.pendingShares.update { it + (token to share) }
                openConversation(stack, direct, token)
            }
            return@LaunchedEffect
        }
        val threadId = current.threadId ?: withContext(Dispatchers.IO) {
            runCatching { app.store.threadFor(current.addresses.toSet()) }.getOrNull()
        } ?: return@LaunchedEffect
        // A link's text goes to the conversation's composer, never sent by itself (SPEC §3.2); only to the conversation opened for it (review)
        val body = current.body?.takeIf { it.isNotBlank() }
        if (body != null) app.pendingBodies.update { it + (current.id to body) }
        openConversation(stack, threadId, if (body != null) current.id else 0)
        // From a bubble: the page asked for over the conversation, or Send to with a message to forward
        when (current.page) {
            MainActivity.PAGE_DETAILS -> stack.add(Screen.Details(threadId))
            MainActivity.PAGE_SEARCH -> stack.add(Screen.Search(threadId))
            MainActivity.PAGE_MEDIA -> stack.add(Screen.Media(threadId))
            MainActivity.PAGE_SENDING -> stack.add(Screen.SettingsSending)
        }
        current.forward?.let { stack.add(Screen.ShareTo(it)) }
    }

    // After an update, once: "Updated to x.y.z" with What's new (as ComfyChair); not over the wizard (the family's snackbar decision)
    val updatedTo = stringResource(R.string.whats_new_updated_snackbar)
    val whatsNew = stringResource(R.string.whats_new_title)
    LaunchedEffect(wizard) {
        if (wizard) return@LaunchedEffect
        val version = WhatsNew.takeUpdateNotice(app) ?: return@LaunchedEffect
        if (snackbars.showSnackbar(updatedTo.format(version), actionLabel = whatsNew, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            stack.add(Screen.Settings)
            stack.add(Screen.SettingsAbout)
            stack.add(Screen.SettingsWhatsNew)
        }
    }

    if (wizard) {
        Box(Modifier.fillMaxSize()) {
            WizardScreen(snackbars, scope, onDone = {
                Access.markWizardDone(app)
                wizard = false
            })
            // The restore's messages over the wizard: above its page's button, never over it (the family's decision of 28 Nov 2026: 88 dp – the button's 56 dp, 16 dp under it and as much between it and the snackbar)
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp)) { data ->
                Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
        return
    }

    val motion = MaterialTheme.motionScheme
    val spatial: FiniteAnimationSpec<IntOffset> = motion.defaultSpatialSpec()
    val effects: FiniteAnimationSpec<Float> = motion.defaultEffectsSpec()
    val fastEffects: FiniteAnimationSpec<Float> = motion.fastEffectsSpec()
    val shift = with(LocalDensity.current) { 30.dp.roundToPx() }
    val undo = stringResource(R.string.button_undo)
    /** Messages deleted with Undo (SPEC §2.6, as Contacts' delete): gone from the conversation at once, from the provider when the snackbar goes. */
    val deleteWithUndo = rememberDeleteWithUndo(snackbars, scope)
    // One at a time: a second tap while the thread is looked up (a double tap on a result) is ignored
    var opening by remember { mutableStateOf<Job?>(null) }
    val messageNumber: (String) -> Unit = { number ->
        if (opening?.isActive != true) opening = scope.launch {
            val threadId = withContext(Dispatchers.IO) { runCatching { app.store.threadFor(setOf(number)) }.getOrNull() } ?: return@launch
            openConversation(stack, threadId)
        }
    }
    // "Send to" chose a conversation (SPEC §5.16): what is shared goes into its composer, the conversation in the chooser's place over the list
    val deliverShare: (Shared, Long) -> Unit = { shared, threadId ->
        val token = SystemClock.elapsedRealtimeNanos()
        app.pendingShares.update { it + (token to shared) }
        openConversation(stack, threadId, token)
    }
    // A new conversation for it: its thread found or made, then as above
    val shareToNew: (Shared, Set<String>) -> Unit = { shared, numbers ->
        if (opening?.isActive != true) opening = scope.launch {
            val threadId = withContext(Dispatchers.IO) { runCatching { app.store.threadFor(numbers) }.getOrNull() } ?: return@launch
            deliverShare(shared, threadId)
        }
    }
    // Forward (SPEC §5.3.6): a message's content to "Send to", over the conversation
    val forward: (Shared) -> Unit = { shared -> stack.add(Screen.ShareTo(shared)) }
    // What a page did, with its Undo, said in the shell: the snackbar and its Undo outlive the page (a selection's archive, Mark all as read)
    val showUndoable: (String, () -> Unit) -> Unit = { message, undo ->
        val undoLabel = app.getString(R.string.button_undo)
        scope.launch {
            snackbars.currentSnackbarData?.dismiss()
            if (snackbars.showSnackbar(message, actionLabel = undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
        }
    }
    // A conversation archived or deleted from inside it (its menu, Details): back to where it was opened from – the list or Archive –, with what happened and its Undo
    val leaveConversation: (String, (() -> Unit)?) -> Unit = { message, undo ->
        while (stack.size > 1 && (stack.last() is Screen.Conversation || stack.last() is Screen.Details)) stack.removeAt(stack.lastIndex)
        if (message.isNotEmpty()) {
            val undoLabel = app.getString(R.string.button_undo)
            scope.launch {
                snackbars.currentSnackbarData?.dismiss()
                if (snackbars.showSnackbar(message, actionLabel = undo?.let { undoLabel }, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo?.invoke()
            }
        }
    }
    // A search result (SPEC §5.9): its conversation at that message, in place of the search and the conversation it was opened from; Archive stays under it
    val openAtWith: (Long, String, Boolean) -> Unit = { threadId, key, details ->
        while (stack.size > 1 && (stack.last() is Screen.Search || stack.last() is Screen.Media || stack.last() is Screen.Conversation || stack.last() is Screen.Details)) stack.removeAt(stack.lastIndex)
        stack.add(Screen.Conversation(threadId, key, session = System.nanoTime(), details = details))
    }
    val openAt: (Long, String) -> Unit = { threadId, key -> openAtWith(threadId, key, false) }
    // A conversation found by name in one conversation's search: in its place, Archive kept under it
    val openFromSearch: (Long) -> Unit = { threadId ->
        while (stack.size > 1 && (stack.last() is Screen.Search || stack.last() is Screen.Media || stack.last() is Screen.Conversation || stack.last() is Screen.Details)) stack.removeAt(stack.lastIndex)
        stack.add(Screen.Conversation(threadId))
    }
    // Several recipients (SPEC §5.5 Next): their conversation, the existing one if there is one
    val messageGroup: (List<String>) -> Unit = { numbers ->
        if (opening?.isActive != true) opening = scope.launch {
            val threadId = withContext(Dispatchers.IO) { runCatching { app.store.threadFor(numbers.toSet()) }.getOrNull() } ?: return@launch
            openConversation(stack, threadId)
        }
    }

    // The blocked list read again on every return (review): the role may have come or gone on the system's page meanwhile
    LifecycleResumeEffect(Unit) {
        app.blocked.refresh()
        onPauseOrDispose { }
    }

    CompositionLocalProvider(LocalAvatarColors provides display.avatarColors, LocalLastFirst provides display.lastFirst, LocalSnackbars provides snackbars, LocalMessageScope provides scope, LocalSnackbarLift provides snackbarLift, LocalSnackbarRaise provides snackbarRaise) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            snackbarHost = {
                // Above the system's navigation area, as the family's hosts (decisions-snackbars; Dialer's): with none the snackbar lay over the gesture line (owner, 1 Dec 2026); a page that covers the bottom raises it further
                SnackbarHost(snackbars, Modifier.navigationBarsPadding().padding(bottom = snackbarRaise.value)) { data ->
                    Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp).onSizeChanged { snackbarHeight = with(density) { it.height.toDp() } })
                }
            },
        ) { padding ->
            NavDisplay(
                backStack = stack,
                onBack = back,
                // No bars here (the pages bring their own), so this is only the snackbar's room: none
                modifier = Modifier.fillMaxSize().padding(padding),
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>(), rememberViewModelStoreNavEntryDecorator()),
                // Shared axis X between a page and the pages it opens
                transitionSpec = {
                    (slideInHorizontally(spatial) { shift } + fadeIn(effects)) togetherWith
                        (slideOutHorizontally(spatial) { -shift } + fadeOut(fastEffects))
                },
                popTransitionSpec = {
                    (slideInHorizontally(spatial) { -shift } + fadeIn(effects)) togetherWith
                        (slideOutHorizontally(spatial) { shift } + fadeOut(fastEffects))
                },
                predictivePopTransitionSpec = {
                    (slideInHorizontally(spatial) { -shift } + fadeIn(effects)) togetherWith
                        (slideOutHorizontally(spatial) { shift } + fadeOut(fastEffects))
                },
                entryProvider = entryProvider {
                    entry<Screen.Home> {
                        ConversationListScreen(
                            onOpenConversation = { openConversation(stack, it) },
                            onNewConversation = { stack.add(Screen.NewConversation) },
                            onOpenSettings = { stack.add(Screen.Settings) },
                            onOpenArchive = { stack.add(Screen.Archive) },
                            onOpenBlocked = { stack.add(Screen.Blocked) },
                            onOpenScheduled = { stack.add(Screen.Scheduled) },
                            onDelete = deleteWithUndo,
                            onUndoable = showUndoable,
                            onOpenAt = openAt,
                        )
                    }
                    entry<Screen.Media> { key ->
                        MediaScreen(key.threadId, onBack = back, onOpenAt = openAtWith, onDelete = deleteWithUndo)
                    }
                    entry<Screen.Search> { key ->
                        SearchScreen(key.threadId, onBack = back, onOpenConversation = openFromSearch, onOpenAt = openAt)
                    }
                    entry<Screen.Archive> {
                        // A conversation opened from Archive comes back to it
                        ArchiveScreen(onBack = back, onOpenConversation = { stack.add(Screen.Conversation(it)) }, onDelete = deleteWithUndo, onUndoable = showUndoable)
                    }
                    entry<Screen.Scheduled> {
                        // Edit: the conversation with that message back in its composer
                        ScheduledScreen(onBack = back, onEdit = { people, id ->
                            // Its conversation by its people, the thread the provider has now (review)
                            if (opening?.isActive != true) opening = scope.launch {
                                val threadId = withContext(Dispatchers.IO) { runCatching { app.store.threadFor(people.toSet()) }.getOrNull() } ?: return@launch
                                val token = SystemClock.elapsedRealtimeNanos()
                                app.pendingEdits.update { it + (token to id) }
                                openConversation(stack, threadId, token)
                            }
                        })
                    }
                    entry<Screen.Blocked> {
                        // A conversation opened from the folder comes back to it
                        BlockedScreen(onBack = back, onOpenConversation = { stack.add(Screen.Conversation(it)) }, onDelete = deleteWithUndo, onUndoable = showUndoable)
                    }
                    entry<Screen.ShareTo> { key ->
                        ShareScreen(
                            key.shared,
                            onClose = back,
                            onPick = { deliverShare(key.shared, it) },
                            onNewConversation = { stack.add(Screen.NewConversationToShare(key.shared)) },
                        )
                    }
                    entry<Screen.NewConversationToShare> { key ->
                        val model = viewModel { NewConversationViewModel(app, createSavedStateHandle()) }
                        NewConversationScreen(model, onBack = back, onPick = { shareToNew(key.shared, setOf(it)) }, onPickMany = { shareToNew(key.shared, it.toSet()) })
                    }
                    entry<Screen.NewConversation> {
                        val model = viewModel { NewConversationViewModel(app, createSavedStateHandle()) }
                        // The conversation takes this page's place: Back from it returns to the list
                        NewConversationScreen(model, onBack = back, onPick = messageNumber, onPickMany = messageGroup)
                    }
                    entry<Screen.Conversation> { key ->
                        val model = viewModel { ConversationViewModel(app, key.threadId, key.delivery) }
                        ConversationScreen(
                            model,
                            onBack = back,
                            // The thread the conversation shows now: a send after its last message went makes a new one (review)
                            onOpenDetails = { stack.add(Screen.Details(model.threadNow())) },
                            onMessageNumber = messageNumber,
                            onDelete = deleteWithUndo,
                            onOpenSendingSettings = { stack.add(Screen.SettingsSending) },
                            onLeave = leaveConversation,
                            onSearch = { stack.add(Screen.Search(model.threadNow())) },
                            onMedia = { stack.add(Screen.Media(model.threadNow())) },
                            onForward = forward,
                            at = key.at,
                            atDetails = key.details,
                            onSentSeparately = { result ->
                                // Only this conversation leaves: a page opened over it meanwhile stays (review)
                                if (stack.lastOrNull() == key) back()
                                val said = if (result.failed == 0) app.getString(R.string.msg_sent_separately, result.sent) else app.getString(R.string.msg_sent_separately_partly, result.sent, result.failed)
                                scope.launch { snackbars.showSnackbar(said, duration = SnackbarDuration.Short) }
                            },
                        )
                    }
                    entry<Screen.Details> { key ->
                        val model = viewModel { ConversationViewModel(app, key.threadId) }
                        DetailsScreen(model, onBack = back, onMessageNumber = messageNumber, onOpenSendingSettings = { stack.add(Screen.SettingsSending) }, onLeave = leaveConversation, onDelete = deleteWithUndo, onMedia = { stack.add(Screen.Media(key.threadId)) })
                    }
                    entry<Screen.Settings> {
                        SettingsRootScreen(
                            onBack = back,
                            onOpenSending = { stack.add(Screen.SettingsSending) },
                            onOpenMms = { stack.add(Screen.SettingsMms) },
                            onOpenAppearance = { stack.add(Screen.SettingsAppearance) },
                            onOpenNotifications = { stack.add(Screen.SettingsNotifications) },
                            onOpenBlocking = { stack.add(Screen.SettingsBlocking) },
                            onOpenLanguage = { stack.add(Screen.SettingsLanguage) },
                            onOpenBackup = { stack.add(Screen.SettingsBackup) },
                            onOpenReset = { stack.add(Screen.SettingsReset) },
                            onOpenAbout = { stack.add(Screen.SettingsAbout) },
                        )
                    }
                    entry<Screen.SettingsSending> { SendingScreen(onBack = back) }
                    entry<Screen.SettingsMms> { MmsScreen(onBack = back) }
                    entry<Screen.SettingsAppearance> { AppearanceScreen(onBack = back) }
                    entry<Screen.SettingsNotifications> { NotificationsScreen(onBack = back) }
                    entry<Screen.SettingsBlocking> { BlockingScreen(onBack = back, onOpenList = { stack.add(Screen.SettingsBlockedNumbers) }, onOpenPrefixes = { stack.add(Screen.SettingsBlockingPrefixes) }, onOpenWords = { stack.add(Screen.SettingsBlockingWords) }) }
                    entry<Screen.SettingsBlockingPrefixes> { PrefixesScreen(onBack = back) }
                    entry<Screen.SettingsBlockingWords> { WordsScreen(onBack = back) }
                    entry<Screen.SettingsBlockedNumbers> { BlockedNumbersScreen(onBack = back) }
                    entry<Screen.SettingsAbout> {
                        AboutScreen(
                            onBack = back,
                            onOpenWhatsNew = { stack.add(Screen.SettingsWhatsNew) },
                            onOpenLicense = { stack.add(Screen.SettingsLicense) },
                            onOpenLicenses = { stack.add(Screen.SettingsLicenses) },
                        )
                    }
                    entry<Screen.SettingsLicenses> { LicensesScreen(onBack = back) }
                    entry<Screen.SettingsLanguage> { LanguageScreen(onBack = back) }
                    entry<Screen.SettingsBackup> { BackupScreen(onBack = back, snackbars = snackbars, messageScope = scope) }
                    entry<Screen.SettingsReset> { ResetScreen(onBack = back) }
                    entry<Screen.SettingsWhatsNew> { WhatsNewScreen(onBack = back) }
                    entry<Screen.SettingsLicense> { AppLicenseScreen(onBack = back) }
                },
            )
        }
    }
}

/** [threadId]'s conversation over the list: whatever was open goes, so Back from it returns to the list (SPEC §3.1). */
private fun openConversation(stack: NavBackStack<NavKey>, threadId: Long, delivery: Long = 0) {
    while (stack.size > 1) stack.removeAt(stack.lastIndex)
    stack.add(Screen.Conversation(threadId, delivery = delivery))
}

/** Whether a direct share may go straight to [threadId]: a conversation there now, every one in it can be written to, not in the Blocked folder, not being deleted (review: the shortcut may be stale). */
private suspend fun canTakeShare(app: MessagesApplication, threadId: Long): Boolean = runCatching {
    val people = app.store.participants(threadId)
    people.isNotEmpty() && people.all(Addresses::canReply) &&
        app.database.flags().get(Conversations.key(people))?.caught != true &&
        DeleteQueue.thread(threadId) !in app.deletes.hidden.value
}.getOrDefault(false)
