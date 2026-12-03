package sh.hnet.messages.ui.bubble

import androidx.core.net.toUri
import androidx.compose.ui.res.stringResource
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import sh.hnet.messages.DisplaySettings
import sh.hnet.messages.MainActivity
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.notify.ConversationShortcuts
import sh.hnet.messages.ui.components.LocalAvatarColors
import sh.hnet.messages.ui.components.LocalLastFirst
import sh.hnet.messages.ui.components.LocalMessageScope
import sh.hnet.messages.ui.components.LocalSnackbarLift
import sh.hnet.messages.ui.components.LocalSnackbarRaise
import sh.hnet.messages.ui.components.LocalSnackbars
import sh.hnet.messages.ui.components.rememberDeleteWithUndo
import sh.hnet.messages.ui.conversation.ConversationScreen
import sh.hnet.messages.ui.conversation.ConversationViewModel
import sh.hnet.messages.ui.theme.MessagesTheme

/**
 * A conversation as a bubble (SPEC §5.12; owner, 2 Dec 2026: variant 1): the conversation's screen alone – messages, composer, attachments, voice notes, the viewer –, Open in the app in Back's place; Details, Search, Media and files, Forward, a number in the text and the Sending settings open the app there (the bubble folds as the app comes up). The system shows it when the user lets the app's or this conversation's notifications bubble.
 */
class BubbleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val threadId = intent.getLongExtra(EXTRA_THREAD_ID, -1L)
        if (threadId <= 0) {
            finish()
            return
        }
        setContent {
            MessagesTheme {
                BubbleApp(threadId)
            }
        }
    }

    companion object {
        private const val EXTRA_THREAD_ID = "sh.hnet.messages.extra.BUBBLE_THREAD"

        /** The bubble's way in, one per conversation (its data tells them apart); mutable, as the system wants a bubble's intent. */
        fun pendingIntent(context: Context, threadId: Long): PendingIntent = PendingIntent.getActivity(
            context,
            threadId.toInt(),
            Intent(context, BubbleActivity::class.java).setAction(Intent.ACTION_VIEW).setData("bubble://thread/$threadId".toUri()).putExtra(EXTRA_THREAD_ID, threadId),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/** The bubble's shell: the app's locals, its own snackbars (above the navigation area, as the family's), the conversation. */
@Composable
private fun BubbleApp(threadId: Long) {
    val context = LocalContext.current
    val app = context.applicationContext as MessagesApplication
    val display by app.preferences.display.collectAsStateWithLifecycle(DisplaySettings())
    val snackbars = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var snackbarHeight by remember { mutableStateOf(0.dp) }
    val snackbarLift = if (snackbars.currentSnackbarData != null) snackbarHeight else 0.dp
    val snackbarRaise = remember { mutableStateOf(0.dp) }
    val deleteWithUndo = rememberDeleteWithUndo(snackbars, scope)
    val model: ConversationViewModel = viewModel { ConversationViewModel(app, threadId) }
    // The app at this conversation, with a page over it when asked
    val openInApp: (String?, String?) -> Unit = { page, forward ->
        val intent = ConversationShortcuts.intent(context, model.threadNow())
        page?.let { intent.putExtra(MainActivity.EXTRA_PAGE, it) }
        forward?.let { intent.putExtra(MainActivity.EXTRA_FORWARD, it) }
        runCatching { context.startActivity(intent) }
    }
    val undoLabel = stringResource(R.string.button_undo)
    CompositionLocalProvider(LocalAvatarColors provides display.avatarColors, LocalLastFirst provides display.lastFirst, LocalSnackbars provides snackbars, LocalMessageScope provides scope, LocalSnackbarLift provides snackbarLift, LocalSnackbarRaise provides snackbarRaise) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            snackbarHost = {
                SnackbarHost(snackbars, Modifier.navigationBarsPadding().padding(bottom = snackbarRaise.value)) { data ->
                    Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp).onSizeChanged { snackbarHeight = with(density) { it.height.toDp() } })
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                ConversationScreen(
                    model,
                    onBack = { openInApp(null, null) },
                    onOpenDetails = { openInApp(MainActivity.PAGE_DETAILS, null) },
                    // A number in the text: its conversation in the app
                    onMessageNumber = { number -> runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                    onDelete = deleteWithUndo,
                    onOpenSendingSettings = { openInApp(MainActivity.PAGE_SENDING, null) },
                    onSentSeparately = { result ->
                        val said = if (result.failed == 0) app.getString(R.string.msg_sent_separately, result.sent) else app.getString(R.string.msg_sent_separately_partly, result.sent, result.failed)
                        scope.launch { snackbars.showSnackbar(said, duration = SnackbarDuration.Short) }
                    },
                    // Archived or deleted from the bubble: said here, with Undo; the bubble stays until its notification goes
                    onLeave = { message, undo ->
                        if (message.isNotEmpty()) scope.launch {
                            snackbars.currentSnackbarData?.dismiss()
                            if (snackbars.showSnackbar(message, actionLabel = undo?.let { undoLabel }, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo?.invoke()
                        }
                    },
                    onSearch = { openInApp(MainActivity.PAGE_SEARCH, null) },
                    onMedia = { openInApp(MainActivity.PAGE_MEDIA, null) },
                    onForward = { shared -> openInApp(null, Json.encodeToString(shared)) },
                    inBubble = true,
                )
            }
        }
    }
}
