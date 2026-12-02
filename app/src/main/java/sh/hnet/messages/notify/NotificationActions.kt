package sh.hnet.messages.notify

import android.content.ClipboardManager
import sh.hnet.messages.ui.conversation.codeClip
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.SimChoice
import sh.hnet.messages.phone.Sims

/**
 * A conversation notification's actions (SPEC §5.12): Reply sends the typed text to the conversation's one person as any message (its failure shows as "Not sent"), then the notification shows the reply and the conversation is marked read; Mark as read marks it and the notification goes. Only the app's own notifications send these (the intents are explicit, the receiver not exported).
 */
class NotificationActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // From the data, not the extras: a mutable intent's extras can be filled in by whoever holds the notification
        val data = intent.data ?: return
        val threadId = data.host?.toLongOrNull()?.takeIf { it > 0 } ?: return
        val app = context.applicationContext as MessagesApplication
        val reply = if (intent.action == ACTION_REPLY) RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()?.takeIf { it.isNotBlank() } else null
        val address = data.getQueryParameter(PARAM_TO)
        // Copy code: at once, nothing else changes (the notification stays: the code may be needed again)
        if (intent.action == ACTION_COPY_CODE) {
            data.getQueryParameter(PARAM_CODE)?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }?.let { code ->
                runCatching { context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(codeClip(code)) }
            }
            return
        }
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            val colors = runCatching { app.preferences.display.first().avatarColors }.getOrDefault(false)
            try {
                when (intent.action) {
                    ACTION_REPLY -> reply(app, threadId, address, reply, colors)
                    ACTION_MARK_READ -> {
                        val at = System.currentTimeMillis()
                        app.store.markRead(threadId, upTo = at)
                        // Posted again rather than cancelled: a message that came meanwhile keeps its notification
                        MessageNotifications.showConversation(app, app.store, app.people, threadId, colors, alert = false)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't act on a notification: ${e.javaClass.simpleName}")
                // A reply that failed on the way: its text kept, and the reply field closed
                if (reply != null) {
                    runCatching { MessageNotifications.showReplyNotSent(app, address.orEmpty(), reply) }
                    runCatching { MessageNotifications.showConversation(app, app.store, app.people, threadId, colors, alert = false) }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun reply(app: MessagesApplication, threadId: Long, address: String?, text: String?, colors: Boolean) {
        if (text == null) {
            // Nothing to send: the notification is posted again so its reply field closes
            MessageNotifications.showConversation(app, app.store, app.people, threadId, colors, alert = false)
            return
        }
        // The address the notification was made for: it still works when the thread went meanwhile (its messages deleted)
        val to = address?.takeIf { Addresses.canReply(it) } ?: app.store.participants(threadId).singleOrNull()?.takeIf { Addresses.canReply(it) }
        // The conversation's SIM is off: the reply goes with the other one, and the notification says which (SPEC-sim-and-composer §9)
        val participants = app.store.participants(threadId).ifEmpty { listOfNotNull(to) }
        val sims = Sims.active(app)
        // gone() already needs a SIM in the phone: with one of two switched off only one is active
        val other = if (SimChoice.gone(app.sims.remembered(participants), sims) != null) {
            sims.firstOrNull { it.subId == app.sims.subIdWithoutAsking(participants, threadId) }
        } else {
            null
        }
        // A group (SPEC §5.6): one group MMS to everyone, as the conversation itself answers – or, where the carrier has no group MMS, each their own SMS; the notification stays the group's
        val sent = if (participants.size > 1) replyToGroup(app, threadId, participants, text, other?.subId) else to?.let { app.sender.send(it, text, other?.subId) }
        if (sent == null) {
            // Not even written: the notification keeps the text, so the reply isn't lost silently (a group's names everyone)
            MessageNotifications.showReplyNotSent(app, if (participants.size > 1) participants else listOfNotNull(to), text)
            MessageNotifications.showConversation(app, app.store, app.people, threadId, colors, alert = false)
            return
        }
        val at = System.currentTimeMillis()
        // The reply in the notification first (as the system expects after a reply), then read up to now (a message arriving meanwhile stays unread): it stays until dismissed. A thread made anew takes the notification over
        if (sent != threadId) MessageNotifications.cancelConversation(app, threadId, keepBubble = false)
        MessageNotifications.showConversation(app, app.store, app.people, sent, colors, alert = false, reply = text, replyBy = other?.let { app.getString(R.string.label_reply_with_sim, it.name) })
        app.store.markRead(sent, upTo = at)
    }

    /**
     * A reply to a group: the thread when it went (to some at least), else null (the notification keeps the text). As one group MMS – to its thread as it is now (review: one deleted meanwhile) and not to oneself –, or each their own SMS where the carrier has no group MMS: those it couldn't be written for get their own "Not sent" with the text, so no one gets it twice when it is sent again (review).
     */
    private suspend fun replyToGroup(app: MessagesApplication, threadId: Long, people: List<String>, text: String, chosen: Int?): Long? {
        if (!people.all { Addresses.canReply(it) }) return null
        val subId = chosen ?: app.sims.subIdWithoutAsking(people, threadId)
        val limits = OutgoingFiles.limits(app, Sims.real(subId))
        val to = Sims.withoutOwn(app, people)
        return if (limits.groupMms) {
            val thread = runCatching { app.store.threadFor(people.toSet()) }.getOrNull() ?: return null
            app.mmsSender.send(thread, to, text.trim(), null, emptyList(), subId)?.let { thread }
        } else {
            val failed = to.filter { app.sender.send(it, text, chosen) == null }
            // None went: the caller's one "Not sent" for the group
            if (failed.size == to.size) return null
            failed.forEach { MessageNotifications.showReplyNotSent(app, it, text) }
            threadId
        }
    }

    companion object {
        private const val TAG = "NotificationActions"
        const val ACTION_REPLY = "sh.hnet.messages.action.REPLY"
        const val ACTION_MARK_READ = "sh.hnet.messages.action.MARK_READ"
        const val ACTION_COPY_CODE = "sh.hnet.messages.action.COPY_CODE"
        private const val PARAM_CODE = "code"
        const val KEY_REPLY = "reply"
        private const val PARAM_TO = "to"

        /** An explicit intent for [threadId]'s action; its data carries the thread (and a reply's [address]) and tells the threads' intents apart. */
        fun intent(context: Context, action: String, threadId: Long, address: String? = null, code: String? = null): Intent {
            val data = Uri.Builder().scheme("notification").authority(threadId.toString()).apply {
                address?.let { appendQueryParameter(PARAM_TO, it) }
                code?.let { appendQueryParameter(PARAM_CODE, it) }
            }.build()
            return Intent(action, data, context, NotificationActions::class.java)
        }
    }
}
