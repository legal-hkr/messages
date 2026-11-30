package sh.hnet.messages.data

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
 * Deleting messages with Undo (SPEC §2.6; the family's delayed delete where data lives in a system provider, as Contacts' `DeleteQueue`): the messages leave the conversation at once, the provider is told only when the Undo snackbar has gone or the app has left the screen. One delete waits at a time: the next one carries out the one before.
 */
class DeleteQueue(private val scope: CoroutineScope, private val store: MessageStore, private val database: MessagesDatabase, private val deleted: () -> Unit = {}) {
    private val _waiting = MutableStateFlow<Set<String>?>(null)

    /** The messages (keys) whose delete can still be undone. */
    val waiting: StateFlow<Set<String>?> = _waiting

    private val _hidden = MutableStateFlow<Set<String>>(emptySet())

    /** The messages the views leave out: the waiting delete's, and those being deleted until the views have read the provider again. */
    val hidden: StateFlow<Set<String>> = _hidden

    fun delete(keys: Set<String>) {
        commit()
        _hidden.update { it + keys }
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
        _waiting.value = null
        // In the app's scope, not a screen's: the delete is done even when the page that asked for it is gone
        scope.launch(Dispatchers.IO) {
            try {
                store.delete(keys)
                // What the app kept about them goes too
                database.meta().deleteAll(keys.toList())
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

    private companion object {
        const val TAG = "DeleteQueue"
        const val LINGER = 1_000L
    }
}
