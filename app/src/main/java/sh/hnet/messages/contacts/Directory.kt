package sh.hnet.messages.contacts

import android.content.Context
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.telephony.PhoneNumberUtils
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import sh.hnet.messages.model.Avatars
import sh.hnet.messages.model.ContactNumber
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.Recipient
import sh.hnet.messages.phone.Region

/** A contact a new conversation can go to, and how it is drawn ([person]: name, photo, letters). */
data class DirectoryEntry(val recipient: Recipient, val person: Person)

/**
 * The contacts with a number, for a new conversation (SPEC §5.5): read in one pass over the storage's names, nicknames and numbers, as Dialer reads them, sorted by the name shown. Never kept beyond the screen, never written. Blocking: off the main thread.
 */
object Directory {
    suspend fun read(context: Context, lastFirst: Boolean): List<DirectoryEntry> {
        val resolver = context.contentResolver
        val region = Region.of(context)
        val data = HashMap<Long, Read>()
        resolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(
                ContactsContract.Data.CONTACT_ID, ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA3,
                ContactsContract.Data.DATA5, ContactsContract.Data.DATA7, ContactsContract.Data.DATA8, ContactsContract.Data.DATA9,
                ContactsContract.Data.IS_SUPER_PRIMARY, ContactsContract.Data.RAW_CONTACT_ID, ContactsContract.Contacts.NAME_RAW_CONTACT_ID,
            ),
            "${ContactsContract.Data.MIMETYPE} IN (?, ?, ?) AND ${ContactsContract.Data.HAS_PHONE_NUMBER} = 1",
            arrayOf(StructuredName.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE),
            ContactsContract.Data._ID,
        )?.use { c ->
            while (c.moveToNext()) {
                // A page left meanwhile: no need to finish a long address book
                if (c.position % CHECK_EVERY == 0) currentCoroutineContext().ensureActive()
                val read = data.getOrPut(c.getLong(0)) { Read() }
                fun text(column: Int) = c.getString(column)?.trim()?.takeIf { it.isNotEmpty() }
                when (c.getString(1)) {
                    StructuredName.CONTENT_ITEM_TYPE -> {
                        // Given, family, middle, then the phonetic ones. The letters come from the entry the shown name comes from, as Contacts' and Dialer's (a joined "Mama" with "Anna Nowak": M)
                        val shown = !c.isNull(11) && c.getLong(10) == c.getLong(11)
                        if (!read.nameFromShown && (shown || (read.given == null && read.family == null)) && (text(3) != null || text(4) != null)) {
                            read.given = text(3)
                            read.family = text(4)
                            read.nameFromShown = shown
                        }
                        listOfNotNull(text(3), text(4), text(5)).forEach { read.other += it }
                        listOfNotNull(text(6), text(7), text(8)).joinToString(" ").takeIf { it.isNotEmpty() }?.let { read.other += it }
                    }
                    Nickname.CONTENT_ITEM_TYPE -> text(2)?.let { read.other += it }
                    Phone.CONTENT_ITEM_TYPE -> text(2)?.let { number ->
                        val type = if (c.isNull(3)) 0 else c.getInt(3)
                        val entry = ContactNumber(number, Region.display(context, number), type, text(4), c.getInt(9) != 0)
                        // The same number twice (a joined contact's two accounts, "+48 601…" and "601…"): once, the default one if either is
                        val key = PhoneNumbers.e164(number, region) ?: PhoneNumberUtils.normalizeNumber(number)
                        val at = read.keys.indexOf(key)
                        if (at < 0) {
                            read.keys += key
                            read.numbers += entry
                        } else if (entry.isDefault && !read.numbers[at].isDefault) {
                            read.numbers[at] = entry
                        }
                    }
                }
            }
        }
        val locale = Locale.getDefault()
        val result = ArrayList<DirectoryEntry>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.DISPLAY_NAME_ALTERNATIVE,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI, ContactsContract.Contacts.PHOTO_URI,
            ),
            "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1", null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.position % CHECK_EVERY == 0) currentCoroutineContext().ensureActive()
                val id = c.getLong(0)
                val read = data[id] ?: continue
                // Counted with a number but none readable (gone meanwhile): nothing to write to
                if (read.numbers.isEmpty()) continue
                val numbers = read.numbers.sortedByDescending { it.isDefault }
                // A contact without a name shows its number, as everywhere else in the app
                val primary = c.getString(2)?.takeIf { it.isNotBlank() } ?: numbers.first().display
                val alternative = c.getString(3)?.takeIf { it.isNotBlank() }
                val lookupKey = c.getString(1).orEmpty()
                val name = if (lastFirst) alternative ?: primary else primary
                // The name in the other order is searched too ("Anna Nowak" finds "Nowak, Anna")
                val other = (read.other + listOfNotNull(primary, alternative).filter { it != name }).distinct()
                val person = Person(
                    contactId = id,
                    lookupKey = lookupKey,
                    name = primary,
                    alternative = alternative,
                    given = read.given,
                    photo = c.getString(4),
                    largePhoto = c.getString(5),
                    initials = Avatars.initials(read.given, read.family, locale),
                    numberLabel = null,
                )
                result += DirectoryEntry(Recipient(id, lookupKey, name, other, numbers), person)
            }
        }
        val collator = Collator.getInstance(locale)
        return result.sortedWith { a, b -> collator.compare(a.recipient.name, b.recipient.name) }
    }

    private class Read {
        var given: String? = null
        var family: String? = null
        var nameFromShown = false
        val other = ArrayList<String>()
        val numbers = ArrayList<ContactNumber>()
        val keys = ArrayList<String>()
    }

    /** Rows between checks whether the reading is still wanted. */
    private const val CHECK_EVERY = 200
}
