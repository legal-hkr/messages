package sh.hnet.messages.mms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication

/**
 * The system MmsService's answers to the app's MMS requests (a download or a send, LOGIKA §8). Only the system sends them: the intents are the app's own and explicit (mutable for MmsService's HTTP status, one per request), the receiver not exported. The row and the request's stamp are in the data (`mms-download://<row>/<stamp>`, which a fill-in can't change), the kind of download in an extra.
 */
class MmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DOWNLOADED && intent.action != ACTION_SENT) return
        val id = intent.data?.host?.toLongOrNull() ?: return
        val stamp = intent.data?.lastPathSegment?.toLongOrNull() ?: return
        val auto = intent.getBooleanExtra(EXTRA_AUTO, true)
        val result = resultCode
        val http = intent.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)
        // A send's answer carries the carrier's M-Send.conf
        val data = intent.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA)
        val sent = intent.action == ACTION_SENT
        val app = context.applicationContext as MessagesApplication
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                if (sent) app.mmsSender.onSent(id, stamp, result, http, data) else app.mms.onDownloaded(id, stamp, auto, result, http)
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't take a downloaded MMS: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "MmsResult"
        const val ACTION_DOWNLOADED = "sh.hnet.messages.action.MMS_DOWNLOADED"
        const val ACTION_SENT = "sh.hnet.messages.action.MMS_SENT"
        private const val EXTRA_AUTO = "sh.hnet.messages.extra.AUTO"

        /** The answer's intent for download request [stamp] of notification row [id]. */
        /** The answer's intent for send request [stamp] of outgoing row [id]. */
        fun sent(context: Context, id: Long, stamp: Long): Intent =
            Intent(ACTION_SENT, "mms-send://$id/$stamp".toUri(), context, MmsResultReceiver::class.java)

        fun downloaded(context: Context, id: Long, stamp: Long, auto: Boolean): Intent =
            Intent(ACTION_DOWNLOADED, "mms-download://$id/$stamp".toUri(), context, MmsResultReceiver::class.java)
                .putExtra(EXTRA_AUTO, auto)
    }
}
