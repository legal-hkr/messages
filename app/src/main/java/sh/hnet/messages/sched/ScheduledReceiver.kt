package sh.hnet.messages.sched

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication

/** A scheduled message's alarm (the app's own explicit intent), and the phone's start or the app's update, after which every alarm is set again (SPEC §5.13). */
class ScheduledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as MessagesApplication
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                when (intent.action) {
                    ACTION_SEND -> intent.data?.host?.toLongOrNull()?.let { app.scheduled.send(it) }
                    Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> app.scheduled.resume()
                }
            } catch (e: Exception) {
                // The role gone or the database refused: the next start sets the alarms again
                android.util.Log.e("ScheduledReceiver", "Couldn't handle a scheduled message: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_SEND = "sh.hnet.messages.action.SEND_SCHEDULED"
    }
}
