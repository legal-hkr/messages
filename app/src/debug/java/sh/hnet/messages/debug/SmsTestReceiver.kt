package sh.hnet.messages.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.phone.Sims
import sh.hnet.messages.sms.SmsDeliverReceiver

/**
 * A received SMS from adb (`tools/sms-test.sh`), the debug build only (also the pretend second SIM, extra "sims" 2 or 1, see [Sims.pretendSecond]): the PDU in the extra "pdu" (hex, with its SMSC octets) is read by the platform as a delivered one would be, and goes through the same receiving as a real SMS – Flash SMS, "replace" messages, notifications. The emulator's console can't deliver raw PDUs, so this stands in for the network.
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

    private companion object {
        const val TAG = "SmsTest"
        const val EXTRA_PDU = "pdu"
        const val EXTRA_SIMS = "sims"
    }
}
