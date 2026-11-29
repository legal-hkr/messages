package sh.hnet.messages.mms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SubscriptionManager
import android.util.Log
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.notify.MessageNotifications

/**
 * Receives the carrier's MMS notifications as the default messaging app (LOGIKA D1). Until stage 2a
 * can read and download them, each is kept as it came (its PDU, in the app's private files) and one
 * notification says MMS are waiting; stage 2a downloads them while the carrier still holds them.
 */
class WapPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val pdu = intent.getByteArrayExtra("data") ?: return
        val subId = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, SubscriptionManager.INVALID_SUBSCRIPTION_ID)
        val app = context.applicationContext as MessagesApplication
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                val count = PendingMmsFiles.keep(app, pdu, subId)
                MessageNotifications.showMmsWaiting(app, count)
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't keep an MMS notification: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "WapPush"
    }
}

/** The MMS notifications kept for stage 2a: one file each, named by arrival time and SIM, never backed up. */
object PendingMmsFiles {
    private fun dir(context: Context) = File(context.filesDir, "pending-mms").apply { mkdirs() }

    /** Keeps [pdu] unless the same one is already kept (the carrier repeats a notification); returns how many are waiting. */
    @Synchronized
    fun keep(context: Context, pdu: ByteArray, subId: Int): Int {
        val dir = dir(context)
        val kept = dir.listFiles().orEmpty()
        if (kept.none { it.readBytes().contentEquals(pdu) }) {
            val file = File(dir, "${System.currentTimeMillis()}_$subId.pdu")
            val partial = File(dir, file.name + ".part")
            partial.writeBytes(pdu)
            partial.renameTo(file)
        }
        return dir.listFiles { f -> f.name.endsWith(".pdu") }?.size ?: 0
    }

    fun count(context: Context): Int = dir(context).listFiles { f -> f.name.endsWith(".pdu") }?.size ?: 0
}
