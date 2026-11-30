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
 * The system MmsService's answers to the app's MMS requests (a download, LOGIKA §8). Only the system sends them: the intents are the app's own and explicit (mutable for MmsService's HTTP status, one per request), the receiver not exported. The row and the request's stamp are in the data (`mms-download://<row>/<stamp>`, which a fill-in can't change), the kind of download in an extra.
 */
class MmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DOWNLOADED) return
        val id = intent.data?.host?.toLongOrNull() ?: return
        val stamp = intent.data?.lastPathSegment?.toLongOrNull() ?: return
        val auto = intent.getBooleanExtra(EXTRA_AUTO, true)
        val result = resultCode
        val http = intent.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0)
        val app = context.applicationContext as MessagesApplication
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                app.mms.onDownloaded(id, stamp, auto, result, http)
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
        private const val EXTRA_AUTO = "sh.hnet.messages.extra.AUTO"

        /** The answer's intent for download request [stamp] of notification row [id]. */
        fun downloaded(context: Context, id: Long, stamp: Long, auto: Boolean): Intent =
            Intent(ACTION_DOWNLOADED, "mms-download://$id/$stamp".toUri(), context, MmsResultReceiver::class.java)
                .putExtra(EXTRA_AUTO, auto)
    }
}
