package sh.hnet.messages.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.model.Delivery
import sh.hnet.messages.model.SendOutcome
import sh.hnet.messages.model.SendResults
import sh.hnet.messages.notify.MessageNotifications

/**
 * The radio's answers about a message being sent (LOGIKA §6), one per part, taken one at a time: answers of an earlier try are ignored; the message is sent when all its parts have said so, whatever order they answer in; any failure marks it failed (with its reason in the app's database and a "Not sent" notification when its conversation isn't on screen) or, without service, waiting for service, tried again by [QueueJob]. The provider is changed only while the message is still in the outbox, so a late or repeated answer can't move it. Delivery reports set its delivery status the same way. Only the system sends these (the intents are the app's own, explicit).
 */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L).takeIf { it > 0 } ?: return
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)
        val app = context.applicationContext as MessagesApplication
        val result = resultCode
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                answers.withLock {
                    when (intent.action) {
                        ACTION_SENT -> sent(app, id, attempt, SendResults.classify(result, intent.getIntExtra(EXTRA_ERROR_CODE, 0)))
                        ACTION_DELIVERED -> delivered(app, id, attempt, intent)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't record a sending result: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun sent(app: MessagesApplication, id: Long, attempt: Int, outcome: SendOutcome) {
        val sending = app.sending.get(id)?.takeIf { it.attempt == attempt } ?: return
        when (outcome) {
            SendOutcome.Sent -> {
                val done = sending.copy(sent = sending.sent + 1)
                app.sending.put(done)
                if (done.sent >= done.parts && app.store.moveFromOutbox(id, Telephony.TextBasedSmsColumns.MESSAGE_TYPE_SENT)) {
                    QueueJob.succeeded(app)
                    app.sendResults.tryEmit(id to outcome)
                    // Service is evidently there: the messages still waiting go now, not at the job's next try
                    app.appScope.launch(Dispatchers.IO) { runCatching { QueueJob.sendWaiting(app) } }
                }
            }
            is SendOutcome.Queued -> {
                if (app.store.moveFromOutbox(id, Telephony.TextBasedSmsColumns.MESSAGE_TYPE_QUEUED)) {
                    app.meta.put(MessageMeta("sms:$id", outcome.reason.name, null))
                    QueueJob.schedule(app)
                    app.serviceWatch.start()
                    app.sendResults.tryEmit(id to outcome)
                }
            }
            is SendOutcome.Failed -> {
                if (app.store.moveFromOutbox(id, Telephony.TextBasedSmsColumns.MESSAGE_TYPE_FAILED, outcome.code)) {
                    app.meta.put(MessageMeta("sms:$id", outcome.reason.name, outcome.code))
                    app.sendResults.tryEmit(id to outcome)
                    val row = app.store.smsRow(id) ?: return
                    if (app.visibleThread.value != row.threadId) MessageNotifications.showNotSent(app, app.people, row.threadId, row.address)
                }
            }
        }
    }

    /** A part's delivery report: a failed part makes the message not delivered; delivered when all its parts are (SPEC §5.3.4). */
    private suspend fun delivered(app: MessagesApplication, id: Long, attempt: Int, intent: Intent) {
        val sending = app.sending.get(id)?.takeIf { it.attempt == attempt } ?: return
        val pdu = intent.getByteArrayExtra("pdu") ?: return
        val report = SmsMessage.createFromPdu(pdu, intent.getStringExtra("format")) ?: return
        val row = app.store.smsRow(id) ?: return
        if (row.status == Telephony.TextBasedSmsColumns.STATUS_FAILED) return
        when (SendResults.delivery(report.status)) {
            Delivery.FAILED -> app.store.setSmsStatus(id, Telephony.TextBasedSmsColumns.STATUS_FAILED)
            Delivery.DELIVERED -> {
                val done = sending.copy(delivered = sending.delivered + 1)
                app.sending.put(done)
                if (done.delivered >= done.parts) app.store.setSmsStatus(id, Telephony.TextBasedSmsColumns.STATUS_COMPLETE)
            }
            else -> Unit
        }
    }

    companion object {
        private const val TAG = "SmsStatus"
        const val ACTION_SENT = "sh.hnet.messages.action.SMS_SENT"
        const val ACTION_DELIVERED = "sh.hnet.messages.action.SMS_DELIVERED"
        const val EXTRA_ID = "sh.hnet.messages.extra.MESSAGE_ID"
        const val EXTRA_ATTEMPT = "sh.hnet.messages.extra.ATTEMPT"

        /** The cause the radio or the carrier gave for a failure (`SmsManager`'s "errorCode" extra). */
        private const val EXTRA_ERROR_CODE = "errorCode"

        /** One answer at a time: each reads what the earlier ones wrote. */
        private val answers = Mutex()
    }
}
