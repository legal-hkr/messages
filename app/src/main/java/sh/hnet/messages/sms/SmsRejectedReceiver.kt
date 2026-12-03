package sh.hnet.messages.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.notify.MessageNotifications

/**
 * An SMS the system refused before it reached the app (LOGIKA §7; the default messaging app's broadcast): only a full memory is the user's to fix – a notification on the Problems channel and the card over the list (SPEC §5.18) until a message comes in again or there is room.
 */
class SmsRejectedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_REJECTED_ACTION) return
        if (intent.getIntExtra("result", 0) != Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY) return
        val app = context.applicationContext as MessagesApplication
        app.memoryFull.value = true
        MessageNotifications.showMemoryFull(app)
    }
}
