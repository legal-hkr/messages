package sh.hnet.messages.phone

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import androidx.core.content.edit

/**
 * What the app needs from the system (LOGIKA §2) and the first run's own state (not settings: Reset
 * and backups leave it): the SMS role, which brings every permission the app declares, and – should
 * the user take one back in the system's settings – contacts and notifications. Copied from Dialer's
 * `phone/Access.kt` for the SMS role, kept in step with it.
 */
object Access {
    private const val WIZARD_DONE = "wizard_done"
    private const val ROLE_REFUSED = "role_refused"
    private const val ROLE_DIALOG_GONE = "role_dialog_gone"
    private const val ASKED_NOTIFICATIONS = "asked:notifications"
    private const val ASKED_CONTACTS = "asked:contacts"

    /**
     * A role request answered faster than this showed no dialog: the user ticked "Don't ask again",
     * which the system offers from the second request on, or a restriction screen answered instead.
     */
    const val NO_DIALOG_MS = 1_000L

    private fun Context.firstRun() = getSharedPreferences("first_run", Context.MODE_PRIVATE)

    fun wizardDone(context: Context): Boolean = context.firstRun().getBoolean(WIZARD_DONE, false)

    fun markWizardDone(context: Context) = context.firstRun().edit { putBoolean(WIZARD_DONE, true) }

    fun isDefaultSmsApp(context: Context): Boolean = context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true

    fun notificationsOn(context: Context): Boolean = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun contactsGranted(context: Context): Boolean = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /**
     * The system's role dialog, while it still shows it; null once it came back without one (the
     * system keeps "Don't ask again" itself, so it is learned from the answer) or when the role
     * doesn't exist here. Without it Set opens the system's Default apps.
     */
    fun roleRequest(context: Context): Intent? {
        val roles = context.getSystemService(RoleManager::class.java) ?: return null
        if (!roles.isRoleAvailable(RoleManager.ROLE_SMS) || context.firstRun().getBoolean(ROLE_DIALOG_GONE, false)) return null
        return roles.createRequestRoleIntent(RoleManager.ROLE_SMS)
    }

    /** The role refused; [noDialog] when the answer came without the system's dialog showing. */
    fun markRoleRefused(context: Context, noDialog: Boolean) = context.firstRun().edit {
        putBoolean(ROLE_REFUSED, true)
        if (noDialog) putBoolean(ROLE_DIALOG_GONE, true)
    }

    /** Whether the role was refused at least once: the wizard's row says what that means. */
    fun roleRefused(context: Context): Boolean = context.firstRun().getBoolean(ROLE_REFUSED, false)

    /** The label of the messaging app that is the default now ("Messaging"); null when there is none or it can't be read. */
    fun defaultSmsLabel(context: Context): String? {
        val name = Telephony.Sms.getDefaultSmsPackage(context) ?: return null
        return try {
            val info = context.packageManager.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0))
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun requestedNotifications(context: Context): Boolean = context.firstRun().getBoolean(ASKED_NOTIFICATIONS, false)

    fun markRequestedNotifications(context: Context) = context.firstRun().edit { putBoolean(ASKED_NOTIFICATIONS, true) }

    /** Whether the system still shows its notification dialog: never asked, or asked once and refused. After the second refusal only the system's settings help. */
    fun mayAskNotifications(activity: Activity?): Boolean =
        activity != null && (!requestedNotifications(activity) || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))

    fun markRequestedContacts(context: Context) = context.firstRun().edit { putBoolean(ASKED_CONTACTS, true) }

    /** The same for the contacts. */
    fun mayAskContacts(activity: Activity?): Boolean =
        activity != null && (!activity.firstRun().getBoolean(ASKED_CONTACTS, false) || activity.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS))

    // Pages of the system's settings; a phone that lacks one gets the nearest page it has (as Clock's problem cards)

    /** The system's Default apps page, where the messaging app is chosen; else the settings' main page. */
    fun openDefaultApps(context: Context) = open(context, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent(Settings.ACTION_SETTINGS))

    fun openNotificationSettings(context: Context) =
        open(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName), appPage(context))

    /** The app's page in the system's settings (its permissions). */
    fun openAppPage(context: Context) = open(context, appPage(context), Intent(Settings.ACTION_SETTINGS))

    private fun appPage(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    private fun open(context: Context, intent: Intent, fallback: Intent) {
        for (page in listOf(intent, fallback)) {
            try {
                context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // The next one
            }
        }
    }
}
