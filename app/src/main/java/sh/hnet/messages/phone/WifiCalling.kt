package sh.hnet.messages.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager

/** What an app can tell about Wi-Fi calling: whether a SIM's carrier offers it (its carrier config, with READ_PHONE_STATE); the user's switch and the IMS registration are the system's alone. */
object WifiCalling {
    /** Whether the carrier of subscription [subscriptionId] offers Wi-Fi calling; false without the permission or telephony. */
    fun offered(context: Context, subscriptionId: Int): Boolean {
        if (!SubscriptionManager.isValidSubscriptionId(subscriptionId)) return false
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            val carrier = context.getSystemService(CarrierConfigManager::class.java) ?: return false
            carrier.getConfigForSubId(subscriptionId, CarrierConfigManager.KEY_CARRIER_WFC_IMS_AVAILABLE_BOOL).getBoolean(CarrierConfigManager.KEY_CARRIER_WFC_IMS_AVAILABLE_BOOL)
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Whether the carrier of any active SIM offers Wi-Fi calling. */
    // MissingPermission: READ_PHONE_STATE is checked first
    @SuppressLint("MissingPermission")
    fun offeredByAny(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty().any { offered(context, it.subscriptionId) }
        } catch (_: RuntimeException) {
            false
        }
    }
}
