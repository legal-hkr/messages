package sh.hnet.messages.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.notify.MessageNotifications

/**
 * Declining a call with a message (SPEC §5.15): the system's phone app hands the text over and the default messaging app sends it, without a screen, to each recipient in its own conversation, as any message sent (its failure shows as "Not sent"). Only the system's phone app can start it (`SEND_RESPOND_VIA_MESSAGE`).
 */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        // "smsto:+48601234567", several recipients separated by commas or semicolons
        val recipients = intent.data?.schemeSpecificPart.orEmpty().substringBefore('?').split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val app = applicationContext as MessagesApplication
        app.appScope.launch(Dispatchers.IO) {
            try {
                if (text.isNotBlank()) {
                    recipients.forEach { address ->
                        // Not even written: the notification keeps the text, so the reply isn't lost silently
                        val sent = runCatching { app.sender.send(address, text) }.getOrNull()
                        if (sent == null) MessageNotifications.showReplyNotSent(app, address, text)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't send a reply to a call: ${e.javaClass.simpleName}")
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private companion object {
        const val TAG = "RespondViaMessage"
    }
}
