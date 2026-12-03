package sh.hnet.messages

import kotlinx.serialization.json.Json
import android.content.pm.ShortcutManager
import android.content.ContentResolver
import sh.hnet.messages.share.SharedItem
import sh.hnet.messages.share.Shared
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import sh.hnet.messages.about.WhatsNew
import sh.hnet.messages.ui.MessagesApp
import sh.hnet.messages.ui.OpenRequest
import sh.hnet.messages.ui.theme.MessagesTheme

class MainActivity : ComponentActivity() {

    /** The conversation an intent asked for; the shell follows changes. */
    private val request = mutableStateOf<OpenRequest?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /**
     * The ways in (SPEC §3.2): a notification opens its conversation (only through this app's own intent, which carries the thread); `sms:`, `smsto:`, `mms:` and `mmsto:` links – Dialer's and Contacts' Message among them – open the conversation with exactly those recipients, existing or new. A link's text (`body`) goes into the composer, after its draft.
     */
    private fun handle(intent: Intent?) {
        // Reopened from Recents (after a reboot, say): the old link is not asked again
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val serial = SystemClock.elapsedRealtimeNanos()
        request.value = when (intent.action) {
            // Only through the app's own non-exported entry: no other app opens (and so marks read) a conversation by its thread
            // A bubble's Open in the app may name a page over the conversation, or a message to forward
            ACTION_OPEN_CONVERSATION -> intent.takeIf { it.component?.className == CONVERSATION_ENTRY }?.getLongExtra(EXTRA_THREAD_ID, -1L)?.takeIf { it > 0 }?.let { thread ->
                val forward = intent.getStringExtra(EXTRA_FORWARD)?.let { runCatching { Json.decodeFromString<Shared>(it) }.getOrNull() }
                OpenRequest(serial, threadId = thread, page = intent.getStringExtra(EXTRA_PAGE)?.takeIf { it in PAGES }, forward = forward)
            }
            // A link with a text and nobody to send it to ("Share by SMS" on a web page): "Send to" with the text, as a share (review: it was dropped)
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> recipients(intent)?.let { OpenRequest(serial, addresses = it, body = body(intent)) }
                ?: body(intent)?.takeIf { it.isNotBlank() && isMessagingLink(intent) }?.let { OpenRequest(serial, share = Shared(it.take(MAX_SHARED_TEXT), emptyList())) }
            // Shared from another app (SPEC §5.16): to "Send to", or straight to a conversation picked in the system's sheet (direct share: its shortcut "thread:<id>")
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> shared(intent)?.let { shared ->
                // Direct share's shortcut, only one this app published as a share target (review: any app could name any thread); the shell checks the conversation can take it
                val shortcut = intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID)?.takeIf { it.startsWith(SHORTCUT_PREFIX) && isShareTarget(it) }
                OpenRequest(serial, threadId = shortcut?.removePrefix(SHORTCUT_PREFIX)?.toLongOrNull(), share = shared)
            }
            else -> null
        } ?: return
    }

    private fun isMessagingLink(intent: Intent): Boolean = intent.data?.scheme?.lowercase() in setOf("sms", "smsto", "mms", "mmsto")

    /** The recipients of a messaging link: one or several, separated by commas or semicolons; null for any other link. */
    private fun recipients(intent: Intent): List<String>? {
        val data = intent.data ?: return null
        if (data.scheme !in SCHEMES) return null
        val part = data.schemeSpecificPart.orEmpty().substringBefore('?')
        return part.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
    }

    /** A link's text: `sms:…?body=…`, else the extras other apps use ("sms_body", the share text). */
    private fun body(intent: Intent): String? {
        // Split before decoding: an encoded "&" in the text isn't a separator
        val part = intent.data?.encodedSchemeSpecificPart.orEmpty()
        val fromLink = part.substringAfter('?', "").split('&').firstOrNull { it.startsWith("body=") }?.removePrefix("body=")?.let(Uri::decode)
        return fromLink ?: intent.getStringExtra(EXTRA_SMS_BODY) ?: intent.getStringExtra(Intent.EXTRA_TEXT)
    }

    /** What a share carries: the text (with the subject before it, when an app gives one) and the files, each with its type; null when nothing came. */
    private fun shared(intent: Intent): Shared? {
        // SEND_MULTIPLE may carry its texts as a list (review)
        val texts = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { listOf(it) } ?: intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT).orEmpty()
        val text = (listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT)) + texts.map { it.toString() }).filter { it.isNotBlank() }
            .distinct().joinToString("\n").ifBlank { null }?.take(MAX_SHARED_TEXT)
        val uris = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        }
        // Only files another app hands over (content://, not the system stores this app reads on its own permissions – messages, contacts – nor its own; review); a file:// path would be this app's to read too. The type as the intent says it for one file (asking each provider here would block the start; preparing asks again)
        val single = intent.type?.takeIf { '*' !in it && intent.action == Intent.ACTION_SEND }
        // The provider's name as the resolver reads it: "0@mms" is the MMS store of user 0 (review: a user id slipped the check)
        val items = uris.filter { uri ->
            val authority = uri.authority?.substringAfterLast('@')
            uri.scheme == ContentResolver.SCHEME_CONTENT && authority != null && authority !in OWN_READ && !authority.startsWith(packageName)
        }.take(MAX_SHARED_FILES).map { SharedItem(it.toString(), single) }
        return Shared(text, items).takeIf { !it.empty }
    }

    /** Whether [id] is one of this app's conversation shortcuts offered for direct share. */
    private fun isShareTarget(id: String): Boolean = try {
        getSystemService(ShortcutManager::class.java)?.getShortcuts(ShortcutManager.FLAG_MATCH_DYNAMIC or ShortcutManager.FLAG_MATCH_CACHED)?.any { it.id == id && it.categories?.contains(SHARE_TARGET) == true } == true
    } catch (_: RuntimeException) {
        false
    }

    /** Leaving the screen counts as the user's decision on a delete still waiting for Undo (as Contacts). */
    override fun onStop() {
        super.onStop()
        (application as MessagesApplication).deletes.commit()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            WhatsNew.recordStart(this)
            handle(intent)
        }
        setContent {
            MessagesTheme {
                MessagesApp(request.value)
            }
        }
    }

    companion object {
        /** Open a conversation by its thread ([EXTRA_THREAD_ID]): the app's own notifications, through [CONVERSATION_ENTRY]. */
        const val ACTION_OPEN_CONVERSATION = "sh.hnet.messages.action.OPEN_CONVERSATION"
        const val EXTRA_THREAD_ID = "sh.hnet.messages.extra.THREAD_ID"

        /** A page over the conversation ([PAGE_DETAILS] …), and a message to forward (a `Shared` as JSON): from a bubble, through [CONVERSATION_ENTRY] only. */
        const val EXTRA_PAGE = "sh.hnet.messages.extra.PAGE"
        const val EXTRA_FORWARD = "sh.hnet.messages.extra.FORWARD"
        const val PAGE_DETAILS = "details"
        const val PAGE_SEARCH = "search"
        const val PAGE_MEDIA = "media"
        const val PAGE_SENDING = "sending"
        private val PAGES = setOf(PAGE_DETAILS, PAGE_SEARCH, PAGE_MEDIA, PAGE_SENDING)

        /** The non-exported alias of this activity that the notifications open (the manifest's activity-alias). */
        const val CONVERSATION_ENTRY = "sh.hnet.messages.ConversationEntry"

        private val SCHEMES = setOf("sms", "smsto", "mms", "mmsto")

        /** A conversation's shortcut id ("thread:12"), as direct share names it. */
        private const val SHORTCUT_PREFIX = "thread:"

        /** The direct share category (res/xml/shortcuts.xml). */
        private const val SHARE_TARGET = "sh.hnet.messages.SHARE_TARGET"

        /** Stores this app reads with its own permissions: a share must not hand it their content (review). */
        private val OWN_READ = setOf("sms", "mms", "mms-sms", "com.android.contacts", "contacts", "icc")

        /** At most what a message can hold, kept small enough for the pages' saved state (review: a huge share crashed the app on going to the background). */
        private const val MAX_SHARED_TEXT = 20_000
        private const val MAX_SHARED_FILES = 50

        /** The extra many apps put a message's text in (AOSP Messaging's). */
        private const val EXTRA_SMS_BODY = "sms_body"
    }
}
