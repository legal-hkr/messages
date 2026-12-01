package sh.hnet.messages.provider

import android.content.Context
import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import sh.hnet.messages.model.Search

/**
 * A message whose text matched a search (SPEC §5.9).
 *
 * @param key "sms:12" or "mms:7", as the conversation's bubbles are keyed
 * @param own Sent by the user (its sender then "You")
 * @param sender Who sent a received one, when known (an MMS's From, an SMS's address)
 * @param range Where the query matched in [text]
 */
data class FoundMessage(val key: String, val threadId: Long, val date: Long, val own: Boolean, val sender: String?, val text: String, val range: IntRange)

/**
 * Search in the messages (SPEC §5.9, LOGIKA W3): straight over the system's storage – every SMS body and MMS text part read and matched in memory with the family's search (letters folded, so "zolw" finds "żółw"; at a word's start, as Contacts' and Dialer's), newest first. No index, nothing kept.
 */
class MessageSearch(context: Context) {
    private val resolver = context.contentResolver

    /**
     * The newest [limit] messages matching [query], in [threadId] only when given, leaving out [hidden] (deletes waiting for their Undo). Drafts don't count. Cancellable between rows: a newer query stops an older one.
     */
    suspend fun find(query: String, threadId: Long?, limit: Int, hidden: Set<String>, hiddenThreads: Set<Long> = emptySet()): List<FoundMessage> {
        if (query.isBlank()) return emptyList()
        val found = ArrayList<FoundMessage>()
        val scope = threadId?.let { "thread_id = $it AND " }.orEmpty()
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id", "thread_id", "address", "body", "date", "type"), "$scope type != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}", null, "date DESC")?.use { c ->
            while (c.moveToNext()) {
                coroutineContext.ensureActive()
                val body = c.getString(3) ?: continue
                val range = Search.findText(body, query) ?: continue
                val key = "sms:${c.getLong(0)}"
                // Left out before counting: a conversation waiting for its Undo mustn't fill the page (review)
                if (key in hidden || c.getLong(1) in hiddenThreads) continue
                val type = c.getInt(5)
                found += FoundMessage(key, c.getLong(1), c.getLong(4), type != Telephony.Sms.MESSAGE_TYPE_INBOX, c.getString(2), body, range)
                if (found.size >= limit) break
            }
        }
        // MMS: their text parts, then the messages they belong to
        val texts = HashMap<Long, StringBuilder>()
        resolver.query(PARTS, arrayOf("mid", "text"), "ct = 'text/plain'", null, null)?.use { c ->
            while (c.moveToNext()) {
                coroutineContext.ensureActive()
                val text = c.getString(1) ?: continue
                texts.getOrPut(c.getLong(0)) { StringBuilder() }.apply { if (isNotEmpty()) append('\n') }.append(text)
            }
        }
        val matching = HashMap<Long, Pair<String, IntRange>>()
        for ((id, text) in texts) {
            coroutineContext.ensureActive()
            Search.findText(text.toString(), query)?.let { matching[id] = text.toString() to it }
        }
        val mms = ArrayList<FoundMessage>()
        if (matching.isNotEmpty()) {
            resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "thread_id", "date", "msg_box"), "$scope msg_box != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}", null, "date DESC")?.use { c ->
                while (c.moveToNext()) {
                    coroutineContext.ensureActive()
                    val id = c.getLong(0)
                    val (text, range) = matching[id] ?: continue
                    val key = "mms:$id"
                    if (key in hidden || c.getLong(1) in hiddenThreads) continue
                    val own = c.getInt(3) != Telephony.Mms.MESSAGE_BOX_INBOX
                    // The MMS table keeps seconds; the sender is looked up below, for those shown only (review: a query per match)
                    mms += FoundMessage(key, c.getLong(1), c.getLong(2) * 1000, own, null, text, range)
                    if (mms.size >= limit) break
                }
            }
        }
        return (found + mms).sortedByDescending { it.date }.take(limit).map { if (it.own || !it.key.startsWith("mms:")) it else it.copy(sender = from(it.key.removePrefix("mms:").toLong())) }
    }

    /** An MMS's From (addr type 137), without the composer's placeholder. */
    private fun from(id: Long): String? = resolver.query("content://mms/$id/addr".toUri(), arrayOf("address"), "type = 137", null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() && it != "insert-address-token" } else null
    }

    private companion object {
        val PARTS: Uri = "content://mms/part".toUri()
    }
}
