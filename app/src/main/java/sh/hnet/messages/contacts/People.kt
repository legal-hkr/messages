package sh.hnet.messages.contacts

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Avatars

/**
 * A contact a number belongs to.
 *
 * @param name The name as the contacts storage shows it (given name first)
 * @param alternative The same name family name first ("Nowak, Anna"), for Settings › Display's order
 * @param given The given name, which a group's member is named by (SPEC §5.6)
 * @param photo The thumbnail's address; null for the letter avatar
 * @param largePhoto The full photo, for avatars larger than the thumbnail
 * @param initials The letter avatar's letters (Contacts' rule); null takes the name's first letter
 * @param numberLabel The number's type as the system names it ("Mobile")
 */
data class Person(
    val contactId: Long,
    val lookupKey: String,
    val name: String,
    val alternative: String?,
    val given: String?,
    val photo: String?,
    val largePhoto: String?,
    val initials: String?,
    val numberLabel: String?,
) {
    fun shownName(lastFirst: Boolean): String = if (lastFirst) alternative?.takeIf { it.isNotBlank() } ?: name else name

    /** The contact's page in the contacts app. */
    val uri: Uri get() = ContactsContract.Contacts.getLookupUri(contactId, lookupKey)
}

/**
 * Who stands behind the addresses (SPEC §5.1): the contact of a number, looked up in the contacts
 * storage (`PhoneLookup`, which matches numbers written in any form) and kept until the contacts
 * change. Sender names, e-mail addresses and short codes have no contact. Reads at once: off the main thread.
 */
class People(private val context: Context) {
    private val resolver = context.contentResolver

    /** The answers so far by address key; an address without a contact keeps [NONE]. */
    private val cache = ConcurrentHashMap<String, Any>()

    fun hasAccess(): Boolean = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A change in the contacts, after the answers kept so far were dropped. */
    val changes: Flow<Unit> = changed

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            cache.clear()
            changed.tryEmit(Unit)
        }
    }

    @Volatile
    private var watching = false

    init {
        watch()
    }

    /**
     * One observer for the process's whole life (People lives as long as the application): a contact added while no screen looks still drops the old answers, also for the notifications. Only with access: the system refuses to watch the contacts without it (`SecurityException`), so it starts when access is given.
     */
    @Synchronized
    private fun watch() {
        if (watching || !hasAccess()) return
        watching = try {
            resolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    /** Forgets every answer (contacts access given or taken); access just given starts watching the contacts. */
    fun forget() {
        cache.clear()
        watch()
    }

    /** The contact of [address]; null for none, no access, or an address that can't be one (a sender name). */
    fun of(address: String): Person? {
        if (!hasAccess()) return null
        if (Addresses.kind(address) !in setOf(AddressKind.NUMBER, AddressKind.SHORT_CODE, AddressKind.EMAIL)) return null
        val key = Addresses.key(address)
        cache[key]?.let { return it as? Person }
        val found = try {
            lookup(address)
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            // A provider that refuses the address form
            null
        }
        cache[key] = found ?: NONE
        return found
    }

    private fun lookup(address: String): Person? {
        val email = Addresses.kind(address) == AddressKind.EMAIL
        val filter = if (email) {
            Uri.withAppendedPath(ContactsContract.CommonDataKinds.Email.CONTENT_LOOKUP_URI, Uri.encode(address))
        } else {
            Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
        }
        val columns = if (email) {
            arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.LOOKUP_KEY, ContactsContract.Data.DISPLAY_NAME_PRIMARY, ContactsContract.Data.PHOTO_THUMBNAIL_URI, ContactsContract.Data.PHOTO_URI)
        } else {
            arrayOf(ContactsContract.PhoneLookup.CONTACT_ID, ContactsContract.PhoneLookup.LOOKUP_KEY, ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI, ContactsContract.PhoneLookup.PHOTO_URI, ContactsContract.PhoneLookup.TYPE, ContactsContract.PhoneLookup.LABEL)
        }
        return resolver.query(filter, columns, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val id = c.getLong(0)
            val label = if (email || c.isNull(5)) null else Phone.getTypeLabel(context.resources, c.getInt(5), c.getString(6)).toString()
            val names = names(id)
            Person(
                contactId = id,
                lookupKey = c.getString(1).orEmpty(),
                name = c.getString(2).orEmpty().ifBlank { address },
                alternative = names.alternative,
                given = names.given,
                photo = c.getString(3),
                largePhoto = c.getString(4),
                initials = Avatars.initials(names.given, names.family, Locale.getDefault()),
                numberLabel = label,
            )
        }
    }

    private data class Names(val alternative: String?, val given: String?, val family: String?)

    /** The contact's name family name first, and its given and family names (the letter avatar's letters, Contacts' rule). */
    private fun names(contactId: Long): Names {
        val alternative = resolver.query(ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId), arrayOf(ContactsContract.Contacts.DISPLAY_NAME_ALTERNATIVE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
        val parts = resolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(StructuredName.GIVEN_NAME, StructuredName.FAMILY_NAME),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(contactId.toString(), StructuredName.CONTENT_ITEM_TYPE),
            "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data.IS_PRIMARY} DESC",
        )?.use { c -> if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } to c.getString(1)?.takeIf { it.isNotBlank() } else null to null } ?: (null to null)
        return Names(alternative, parts.first, parts.second)
    }

    private companion object {
        /** An address looked up without a contact. */
        val NONE = Any()
    }
}
