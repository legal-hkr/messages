package sh.hnet.messages.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.phone.Sims
import sh.hnet.messages.sms.SmsDeliverReceiver

/**
 * A received SMS from adb (`tools/sms-test.sh`), the debug build only (also the pretend second SIM, extra "sims" 2 or 1, see [Sims.pretendSecond], and the pretend MMSC, extra "mms", see [PretendMmsc]): the PDU in the extra "pdu" (hex, with its SMSC octets) is read by the platform as a delivered one would be, and goes through the same receiving as a real SMS – Flash SMS, "replace" messages, notifications. The emulator's console can't deliver raw PDUs, so this stands in for the network.
 */
class SmsTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The pretend second SIM, on ("2") or off ("1"): two SIMs' screens on a phone with one; it sends through the real one
        intent.getStringExtra(EXTRA_SIMS)?.let { count ->
            // "ask": two SIMs and no system default, so a new conversation's first Send asks
            Sims.setPretend(context.applicationContext, second = count == "2" || count == "ask", noDefault = count == "ask")
            Log.i(TAG, "Pretend second SIM: ${Sims.pretendSecond.value}, no default: ${Sims.pretendNoDefault}")
            return
        }
        // The pretend MMSC: "new" sends an MMS notification (its download answered from memory), "data" / "nodata" / "gone" set how downloads are answered
        intent.getStringExtra(EXTRA_MMS)?.let { command ->
            mms(context.applicationContext as MessagesApplication, command, intent)
            return
        }
        val hex = intent.getStringExtra(EXTRA_PDU) ?: return
        val pdu = try {
            hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: NumberFormatException) {
            Log.w(TAG, "Not a hex PDU")
            return
        }
        val message = SmsMessage.createFromPdu(pdu, SmsMessage.FORMAT_3GPP) ?: run {
            Log.w(TAG, "The platform couldn't read the PDU")
            return
        }
        Log.i(TAG, "Test SMS: class ${message.messageClass}, replace ${message.isReplace}")
        SmsDeliverReceiver().receive(context.applicationContext as MessagesApplication, listOf(message), SubscriptionManager.getDefaultSmsSubscriptionId(), goAsync())
    }

    private fun mms(app: MessagesApplication, command: String, intent: Intent) {
        PretendMmsc.install(app, app.mms, app.mmsSender)
        when (command) {
            "data" -> PretendMmsc.setAnswer(app, PretendMmsc.Answer.MESSAGE)
            "nodata" -> PretendMmsc.setAnswer(app, PretendMmsc.Answer.NO_DATA)
            "gone" -> PretendMmsc.setAnswer(app, PretendMmsc.Answer.GONE)
            "new" -> {
                val from = intent.getStringExtra(EXTRA_FROM) ?: "+48600111222"
                val code = intent.getStringExtra(EXTRA_CODE) ?: "M1"
                val text = intent.getStringExtra(EXTRA_TEXT) ?: "Test MMS z obrazkiem"
                // To the phone (its own number when the system knows it), and the group's others in Cc
                val own = Sims.active(app).firstNotNullOfOrNull { it.number } ?: "+15555215554"
                val cc = intent.getStringExtra(EXTRA_CC)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                val extras = intent.getStringExtra(EXTRA_EXTRAS)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty().toSet()
                val pdu = PretendMmsc.newMessage(app, from, listOf(own) + cc, text, code, extras)
                val pending = goAsync()
                app.appScope.launch(Dispatchers.IO) {
                    try {
                        app.mms.onWapPush(pdu, SubscriptionManager.getDefaultSmsSubscriptionId())
                    } catch (e: Exception) {
                        // Not the default SMS app, the provider refusing: said in the log, no crash
                        Log.w(TAG, "The pretend MMS wasn't taken: ${e.javaClass.simpleName}")
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
        Log.i(TAG, "Pretend MMSC: $command, downloads answered ${PretendMmsc.answer(app)}")
    }

    private companion object {
        const val TAG = "SmsTest"
        const val EXTRA_PDU = "pdu"
        const val EXTRA_SIMS = "sims"
        const val EXTRA_MMS = "mms"
        const val EXTRA_FROM = "from"
        const val EXTRA_CODE = "code"
        const val EXTRA_TEXT = "text"
        const val EXTRA_CC = "cc"
        const val EXTRA_EXTRAS = "extras"
    }
}
