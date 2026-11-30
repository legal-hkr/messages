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

/**
 * Receives the carrier's WAP push PDUs as the default messaging app (LOGIKA §8): MMS notifications go to [MmsDownloads]. One that can't be taken now is kept as it came (its PDU, in the app's private files) and taken at the next start, so none is lost.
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
                app.mms.onWapPush(pdu, subId)
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't take an MMS notification: ${e.javaClass.simpleName}")
                // Kept as it came, so it isn't lost: taken at the next start
                runCatching { PendingMmsFiles.keep(app, pdu, subId) }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "WapPush"
    }
}

/** MMS notifications kept as they came (stages 1a–1b, LOGIKA D1; or one the app couldn't take): one file each, named by arrival time and SIM, never backed up; taken at start. */
object PendingMmsFiles {
    private fun dir(context: Context) = File(context.filesDir, "pending-mms").apply { mkdirs() }

    /** Keeps [pdu] unless the same one is already kept (the carrier repeats a notification). */
    @Synchronized
    fun keep(context: Context, pdu: ByteArray, subId: Int) {
        val dir = dir(context)
        if (dir.listFiles().orEmpty().any { it.readBytes().contentEquals(pdu) }) return
        val file = File(dir, "${System.currentTimeMillis()}_$subId.pdu")
        val partial = File(dir, file.name + ".part")
        partial.writeBytes(pdu)
        partial.renameTo(file)
    }

    /** Hands each kept notification to [take] with its SIM and arrival, oldest first, and forgets it once taken (one that fails stays for the next start). */
    suspend fun takeAll(context: Context, take: suspend (ByteArray, Int, Long) -> Unit) {
        val files = synchronized(this) { dir(context).listFiles { f -> f.name.endsWith(".pdu") }.orEmpty().sortedBy { it.name } }
        for (file in files) {
            val arrived = file.name.substringBefore('_').toLongOrNull() ?: file.lastModified()
            val subId = file.name.substringAfter('_').substringBefore('.').toIntOrNull() ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID
            try {
                take(file.readBytes(), subId, arrived)
                file.delete()
            } catch (e: Exception) {
                Log.w("WapPush", "A kept MMS notification stays for later: ${e.javaClass.simpleName}")
            }
        }
    }
}
