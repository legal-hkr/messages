package sh.hnet.messages.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import android.util.Log
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.sms.SmsDeliverReceiver

/**
 * A received SMS from adb (`tools/sms-test.sh`), the debug build only: the PDU in the extra "pdu" (hex, with its SMSC octets) is read by the platform as a delivered one would be, and goes through the same receiving as a real SMS – Flash SMS, "replace" messages, notifications. The emulator's console can't deliver raw PDUs, so this stands in for the network.
 */
class SmsTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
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
    }
}
