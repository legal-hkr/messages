package sh.hnet.messages.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.notify.MessageNotifications

/**
 * Receives SMS as the default messaging app (LOGIKA §7, D1: from stage 1a, so nothing is lost while
 * the app holds the role): writes it to the provider's inbox, then the conversation's notification
 * unless the conversation is on screen. The system has already dropped messages from blocked numbers.
 * Flash (class 0) and "replace" messages are kept as ordinary ones until stage 1b-2 handles them.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val app = context.applicationContext as MessagesApplication
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (parts.isEmpty()) return
        val subId = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        val pending = goAsync()
        val first = parts.first()
        // A message without a sender's address is still kept (under an empty one): never dropped
        val address = first.displayOriginatingAddress ?: first.originatingAddress ?: ""
        val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
        app.appScope.launch(Dispatchers.IO) {
            try {
                val threadId = try {
                    store(app, first, address, body, subId)
                } catch (e: Exception) {
                    // Never the message's content or sender in the log
                    Log.e(TAG, "Couldn't store a received SMS: ${e.javaClass.simpleName}")
                    null
                }
                if (threadId == null) {
                    // Not in the provider: the notification keeps the sender and the text, so the message isn't lost silently
                    MessageNotifications.showNotStored(app, address, body)
                } else if (app.visibleThread.value != threadId) {
                    try {
                        val colors = app.preferences.display.first().avatarColors
                        MessageNotifications.showConversation(app, app.store, app.people, threadId, colors)
                    } catch (e: Exception) {
                        Log.e(TAG, "Couldn't notify a received SMS: ${e.javaClass.simpleName}")
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun store(app: MessagesApplication, first: SmsMessage, address: String, body: String, subId: Int): Long? {
        return app.store.insertReceived(
            address = address,
            body = body,
            date = System.currentTimeMillis(),
            sent = first.timestampMillis,
            subId = subId,
            protocol = first.protocolIdentifier,
            replyPath = first.isReplyPathPresent,
            serviceCenter = first.serviceCenterAddress,
        )
    }

    private companion object {
        const val TAG = "SmsDeliver"
    }
}
