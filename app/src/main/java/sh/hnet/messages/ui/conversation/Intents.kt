package sh.hnet.messages.ui.conversation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.net.toUri

/** The other apps a message hands things to (SPEC §5.3.3, §5.3.7a): the browser, the mail and maps apps, Dialer, Contacts. Each returns false when no app answers. */
object Intents {
    fun openLink(context: Context, link: TextLink): Boolean = when (link.kind) {
        LinkKind.URL -> start(context, Intent(Intent.ACTION_VIEW, withScheme(link.value)))
        LinkKind.EMAIL -> start(context, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", link.value, null)))
        LinkKind.ADDRESS -> start(context, Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode(link.value)}".toUri()))
        LinkKind.PHONE -> dial(context, link.value)
        // Taken by the caller off the main thread (Links.openDate): classifying blocks
        LinkKind.DATE -> false
    }

    /** Dialer with the number filled in, not calling it (SPEC §5.3.1). */
    fun dial(context: Context, number: String): Boolean = start(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))

    /** Contacts' new-contact form with the number (or e-mail address) filled in. */
    fun addContact(context: Context, address: String): Boolean {
        val intent = Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
        if ('@' in address) intent.putExtra(ContactsContract.Intents.Insert.EMAIL, address) else intent.putExtra(ContactsContract.Intents.Insert.PHONE, address)
        return start(context, intent)
    }

    /** The contact's page in Contacts. */
    fun openContact(context: Context, contact: Uri): Boolean = start(context, Intent(Intent.ACTION_VIEW, contact))

    /** A link written without its scheme ("example.com") opens as a web address. */
    private fun withScheme(value: String): Uri {
        val uri = value.toUri()
        return if (uri.scheme.isNullOrEmpty()) "https://$value".toUri() else uri
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
