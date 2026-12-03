package sh.hnet.messages.data

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import sh.hnet.messages.provider.MessageStore

/**
 * Deleting messages – or whole conversations, as "thread:<id>" ([thread]) – with Undo (SPEC §2.6; the family's delayed delete where data lives in a system provider, as Contacts' `DeleteQueue`): the messages leave the conversation at once, the provider is told only when the Undo snackbar has gone or the app has left the screen. One delete waits at a time: the next one carries out the one before.
 */
class DeleteQueue(private val scope: CoroutineScope, private val store: MessageStore, private val database: MessagesDatabase, private val threadsDeleted: (List<Long>, Map<Long, String>) -> Unit = { _, _ -> }, private val deleted: () -> Unit = {}) {
    private val _waiting = MutableStateFlow<Set<String>?>(null)

    /** The newest rows when the waiting delete was asked for, read as it is asked: a whole conversation loses only the messages it had then (review: one arriving during the Undo went too). */
    @Volatile
    private var asked: Deferred<MessageStore.Newest?>? = null

    /** The messages (keys) whose delete can still be undone. */
    val waiting: StateFlow<Set<String>?> = _waiting

    private val _hidden = MutableStateFlow<Set<String>>(emptySet())

    /** The messages the views leave out: the waiting delete's, and those being deleted until the views have read the provider again. */
    val hidden: StateFlow<Set<String>> = _hidden

    fun delete(keys: Set<String>) {
        commit()
        _hidden.update { it + keys }
        asked = if (keys.any { it.startsWith(THREAD) }) scope.async(Dispatchers.IO) { runCatching { store.newest() }.getOrNull() } else null
        _waiting.value = keys
    }

    fun undo() {
        val keys = _waiting.value ?: return
        _waiting.value = null
        _hidden.update { it - keys }
    }

    /** Carries the waiting delete out. Safe to call when nothing waits. */
    fun commit() {
        val keys = _waiting.value ?: return
        val newest = asked
        asked = null
        _waiting.value = null
        // In the app's scope, not a screen's: the delete is done even when the page that asked for it is gone
        scope.launch(Dispatchers.IO) {
            try {
                // Whole conversations ("thread:12", SPEC §5.10): their messages, draft and the app's flags go; their SIM stays, a setting of the person's
                val threads = keys.filter { it.startsWith(THREAD) }.mapNotNull { it.removePrefix(THREAD).toLongOrNull() }
                // Unread (the provider refused): nothing of the conversations goes rather than what came during the Undo
                val upTo = if (threads.isNotEmpty()) newest?.await() else null
                if (threads.isNotEmpty() && upTo != null) {
                    // Each thread's flags key, read before its messages go (a thread left empty is gone, and its participants with it)
                    val keyed = threads.map { it to Conversations.key(store.participants(it)) }.filter { it.second.isNotEmpty() }
                    // Their messages' own rows in the app's database too (an SMS id can come back; review)
                    val messages = threads.flatMap { store.messageKeys(it, upTo) }
                    store.deleteThreads(threads, upTo)
                    database.meta().deleteAll(metaKeys(messages))
                    database.sending().delete(messages.filter { it.startsWith("sms:") }.mapNotNull { it.removePrefix("sms:").toLongOrNull() })
                    threads.forEach { database.drafts().delete(it) }
                    // The flags only of conversations now gone: one that got a message during the Undo keeps them – a caught one stays in the Blocked folder (owner's test: a message sent again while the Undo showed was screened as caught, then the delete took the catch away and it landed on the list)
                    database.flags().delete(keyed.filter { (id, _) -> !store.hasMessages(id) }.map { it.second })
                    // Their notifications go with them (review)
                    threadsDeleted(threads, keyed.toMap())
                }
                store.delete(keys)
                // What the app kept about them goes too
                database.meta().deleteAll(metaKeys(keys))
                database.sending().delete(keys.filter { it.startsWith("sms:") }.mapNotNull { it.removePrefix("sms:").toLongOrNull() })
                // A conversation left without messages is gone: its shortcut too
                deleted()
                // The views read the provider again a moment after it changed; until then the messages stay out of sight
                delay(LINGER)
            } catch (e: Exception) {
                // The role gone or the provider refused: the messages show again, as they are still there
                Log.w(TAG, "Couldn't delete messages: ${e.javaClass.simpleName}")
            } finally {
                _hidden.update { it - keys }
            }
        }
    }

    companion object {
        /** A whole conversation's key in a delete: "thread:" and its thread. */
        const val THREAD = "thread:"

        fun thread(threadId: Long): String = "$THREAD$threadId"

        /** What the app keeps about [messages] ("sms:12", "mms:7"): their own rows, their "late:" marks, and an MMS's download and send states (review: a deleted MMS waiting for data kept the data watch going). */
        private fun metaKeys(messages: Collection<String>): List<String> = messages.flatMap { key ->
            val mms = key.removePrefix("mms:").takeIf { key.startsWith("mms:") }
            listOf(key, "late:$key") + if (mms != null) listOf("mms-download:$mms", "mms-send:$mms", "mms-send:at:$mms") else emptyList()
        }

        private const val TAG = "DeleteQueue"
        private const val LINGER = 1_000L
    }
}
