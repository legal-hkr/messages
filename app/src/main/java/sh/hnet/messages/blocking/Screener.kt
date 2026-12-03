package sh.hnet.messages.blocking

import android.telephony.TelephonyManager
import android.util.Log
import kotlinx.coroutines.flow.first
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.IncomingSender
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.Screening
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Access
import sh.hnet.messages.phone.Region

/**
 * The blocking rules applied to a received message (SPEC §5.11, LOGIKA §10): the message is stored as any other; its one-to-one conversation is marked as caught – the Blocked folder, no notification, not counted as unread elsewhere –, by the rule that caught it. A conversation already caught stays caught; one the user called "Not spam" or has written to is left alone. Groups are left alone (the rules speak of a sender, a group has several).
 */
class Screener(private val app: MessagesApplication) {
    /** Whether [threadId] is in the Blocked folder after [text] from [address] came: caught now, or already (and still not exempt). False when it can't be told (never a message lost to a failure). */
    suspend fun screen(threadId: Long, address: String, text: String): Boolean = try {
        val addresses = app.store.participants(threadId)
        val key = Conversations.key(addresses)
        val flags = app.database.flags().get(key)
        when {
            flags?.notSpam == true || addresses.size != 1 -> false
            // Caught before: let go once it is exempt – a contact now, written to, an emergency number (review: caught stayed caught for good)
            flags?.caught == true -> {
                val sender = sender(threadId, address, text)
                if (sender.contact || sender.written || sender.emergency) {
                    release(key)
                    false
                } else {
                    true
                }
            }
            else -> {
                val rules = app.preferences.blocking.first()
                val reason = if (!rules.active) null else Screening.decide(rules, sender(threadId, address, text))
                if (reason != null) {
                    // From a minute before: the message that caught it was stored a moment earlier (an MMS by the second), and the folder's 30 days remove only what came since the catch (review: a single spam SMS stayed for good)
                    val now = System.currentTimeMillis() - CATCH_SLACK_MS
                    // Unpinned: it leaves the list (and Not spam mustn't make a sixth pin)
                    app.database.flags().update(key) { it.copy(caughtBy = reason.encode(), caughtAt = now, pinned = false) }
                    // A notification posted before it was caught goes too
                    MessageNotifications.cancelConversation(app, threadId, keepBubble = false)
                }
                reason != null
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't apply the blocking rules: ${e.javaClass.simpleName}")
        false
    }

    /** Whether [threadId] is in the Blocked folder now (its waiting MMS aren't downloaded by themselves). */
    suspend fun isCaught(threadId: Long): Boolean = try {
        app.database.flags().get(Conversations.key(app.store.participants(threadId)))?.caught == true
    } catch (_: Exception) {
        false
    }

    /** Whether a caught one-to-one conversation is exempt now – its person a contact, written to, an emergency number – and so leaves the folder rather than losing messages (review: the daily removal deleted a new contact's messages). */
    fun exempt(threadId: Long, address: String): Boolean {
        val sender = sender(threadId, address, "")
        return sender.contact || sender.written || sender.emergency
    }

    /** Out of the folder by itself (exempt now): to the list, the rules may catch it again later. */
    suspend fun release(key: String) {
        app.database.flags().update(key) { it.copy(caughtBy = null, caughtAt = null) }
    }

    private fun sender(threadId: Long, address: String, text: String): IncomingSender {
        val region = Region.of(app)
        val emergency = try {
            app.getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(address) == true
        } catch (_: RuntimeException) {
            false
        }
        return IncomingSender(
            kind = Addresses.kind(address),
            // Leniently too: a spoofed number or one in a range the library doesn't know yet still has its digits and calling code (review)
            international = PhoneNumbers.e164(address, region) ?: lenient(address),
            country = PhoneNumbers.regionCode(address, region) ?: lenient(address)?.let(PhoneNumbers::regionOfInternational),
            contact = app.people.of(address) != null,
            contactsKnown = Access.contactsGranted(app),
            emergency = emergency,
            written = app.store.written(threadId),
            text = text,
        )
    }

    /** "+" and the digits of a number written internationally ("+44…", "0044…"); null otherwise. */
    private fun lenient(address: String): String? {
        val a = address.trim()
        val digits = a.filter(Char::isDigit)
        return when {
            a.startsWith("+") && digits.isNotEmpty() -> "+$digits"
            a.startsWith("00") && digits.length > 2 -> "+${digits.drop(2)}"
            else -> null
        }
    }

    private companion object {
        const val CATCH_SLACK_MS = 60_000L
        const val TAG = "Screener"
    }
}
