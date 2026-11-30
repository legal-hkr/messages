package sh.hnet.messages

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
            ACTION_OPEN_CONVERSATION -> intent.takeIf { it.component?.className == CONVERSATION_ENTRY }?.getLongExtra(EXTRA_THREAD_ID, -1L)?.takeIf { it > 0 }?.let { OpenRequest(serial, threadId = it) }
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> recipients(intent)?.let { OpenRequest(serial, addresses = it, body = body(intent)) }
            else -> null
        } ?: return
    }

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

        /** The non-exported alias of this activity that the notifications open (the manifest's activity-alias). */
        const val CONVERSATION_ENTRY = "sh.hnet.messages.ConversationEntry"

        private val SCHEMES = setOf("sms", "smsto", "mms", "mmsto")

        /** The extra many apps put a message's text in (AOSP Messaging's). */
        private const val EXTRA_SMS_BODY = "sms_body"
    }
}
