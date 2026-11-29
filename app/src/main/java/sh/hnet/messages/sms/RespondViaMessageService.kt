package sh.hnet.messages.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import sh.hnet.messages.notify.MessageNotifications

/**
 * Declining a call with a message (SPEC §5.15): the system's phone app hands the text over for the
 * default messaging app to send. Sending comes with stage 1b; until then the text and its number are
 * shown in a "Not sent" notification, so a reply is never lost silently.
 */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            // "smsto:+48601234567", several recipients separated by commas or semicolons
            val recipients = intent.data?.schemeSpecificPart.orEmpty().split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
            if (text.isNotBlank()) recipients.forEach { MessageNotifications.showReplyNotSent(this, it, text) }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
