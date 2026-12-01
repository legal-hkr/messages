package sh.hnet.messages.ui.blocking

import android.content.res.Resources
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.R
import sh.hnet.messages.data.BlockedEntry
import sh.hnet.messages.data.BlockedNumbers
import sh.hnet.messages.data.BlockedState
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.phone.Region

/** A block or unblock under way: taps meanwhile are ignored. */
private val changing = AtomicBoolean(false)

/** Lets the guard go once, whichever comes first: the change done, or its coroutine gone. */
private fun guardRelease(): () -> Unit {
    val once = AtomicBoolean(false)
    return { if (once.compareAndSet(false, true)) changing.set(false) }
}

/** Whether [address] can go on the system's list: a number, a short code or a sender name (the system matches a name exactly – AOSP's `isBlocked`). */
fun canBlock(address: String): Boolean = Addresses.kind(address) in setOf(AddressKind.NUMBER, AddressKind.SHORT_CODE, AddressKind.NAME)

/** What a block or unblock says: a number or a sender, one or several (a sender name is no number). */
private fun said(resources: Resources, addresses: List<String>, number: Int, sender: Int, numbers: Int, senders: Int): String {
    val names = addresses.any { Addresses.kind(it) == AddressKind.NAME }
    return when {
        addresses.size == 1 -> resources.getString(if (names) sender else number)
        else -> resources.getString(if (names) senders else numbers, addresses.size)
    }
}

/**
 * Blocks [addresses] on the system's list at once (SPEC §5.11: from a conversation's menu, its details, the unknown number's card, the list's selection – no dialog), as Dialer's, and offers Undo, which takes off again exactly the rows it added. Nothing added: says why. The conversation stays where it is (the owner, 1 Dec 2026: what then is the user's choice – archive, delete or keep).
 */
fun blockWithUndo(blocked: BlockedNumbers, addresses: List<String>, resources: Resources, snackbars: SnackbarHostState, scope: CoroutineScope) {
    // A second tap while the first is under way would only say "already blocked" over the first one's Undo
    if (!changing.compareAndSet(false, true)) return
    val release = guardRelease()
    scope.launch {
        val result = try {
            blocked.block(addresses)
        } finally {
            release()
        }
        snackbars.currentSnackbarData?.dismiss()
        if (result.added.isEmpty()) {
            when {
                result.failed -> snackbars.showSnackbar(resources.getString(R.string.msg_block_failed), duration = SnackbarDuration.Short)
                result.already > 0 -> snackbars.showSnackbar(resources.getString(R.string.error_already_blocked), duration = SnackbarDuration.Short)
                result.emergency > 0 -> snackbars.showSnackbar(resources.getString(R.string.error_emergency_number), duration = SnackbarDuration.Short)
            }
            return@launch
        }
        val message = said(resources, result.added.map { it.number }, R.string.msg_number_blocked, R.string.msg_sender_blocked, R.string.msg_numbers_blocked, R.string.msg_senders_blocked)
        if (snackbars.showSnackbar(message, actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) blocked.unblock(result.added)
    }.invokeOnCompletion { release() }
}

/** Takes [entries] off the system's list at once and offers Undo, which puts back the rows it took off; [names] say what was unblocked (the conversations' addresses: one number may have two rows – review). */
fun unblockWithUndo(blocked: BlockedNumbers, entries: List<BlockedEntry>, resources: Resources, snackbars: SnackbarHostState, scope: CoroutineScope, names: List<String>? = null) {
    if (!changing.compareAndSet(false, true)) return
    val release = guardRelease()
    scope.launch {
        val removed = try {
            blocked.unblock(entries)
        } finally {
            release()
        }
        snackbars.currentSnackbarData?.dismiss()
        if (removed.isEmpty()) {
            snackbars.showSnackbar(resources.getString(R.string.msg_unblock_failed), duration = SnackbarDuration.Short)
            return@launch
        }
        val message = said(resources, names ?: removed, R.string.msg_number_unblocked, R.string.msg_sender_unblocked, R.string.msg_numbers_unblocked, R.string.msg_senders_unblocked)
        if (snackbars.showSnackbar(message, actionLabel = resources.getString(R.string.button_undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) blocked.block(removed)
    }.invokeOnCompletion { release() }
}

/**
 * What a page can block (Dialer's `BlockTargets`): [addresses] that can go on the list, without the emergency ones, the list's rows that block them, as the system matches, and whether every one is blocked (then the page offers Unblock).
 */
class BlockTargets(val addresses: List<String>, val onList: List<BlockedEntry>, val allBlocked: Boolean) {
    /** Whether it is one sender name (Block sender rather than Block number). */
    val sender: Boolean get() = addresses.size == 1 && Addresses.kind(addresses[0]) == AddressKind.NAME

    /** Blocks them all, or unblocks them all when every one is blocked; with Undo. */
    fun toggle(blocked: BlockedNumbers, resources: Resources, snackbars: SnackbarHostState, scope: CoroutineScope) {
        if (allBlocked) unblockWithUndo(blocked, onList, resources, snackbars, scope, names = addresses) else blockWithUndo(blocked, addresses, resources, snackbars, scope)
    }
}

/** Block number, Block sender, or their Unblock, for one address. */
fun BlockTargets.label(): Int = when {
    allBlocked && sender -> R.string.button_unblock_sender
    allBlocked -> R.string.button_unblock_number
    sender -> R.string.button_block_sender
    else -> R.string.button_block_number
}

/** The [BlockTargets] of [addresses], worked out off the main thread; null while the list can't be read (not the default SMS app) or there is nothing to block. */
@Composable
fun rememberBlockTargets(addresses: List<String>): BlockTargets? {
    val app = LocalContext.current.applicationContext as MessagesApplication
    val state by app.blocked.state.collectAsStateWithLifecycle()
    val region = remember { Region.of(app) }
    val targets by produceState<BlockTargets?>(null, addresses, state) {
        // Nothing while worked out: a tap meanwhile mustn't act on the previous addresses (review)
        value = null
        val ready = state as? BlockedState.Ready ?: run {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val allowed = addresses.filter { canBlock(it) && !app.blocked.isEmergency(it) }.distinct()
            // All or nothing: a selection with an address that can't be blocked isn't blocked in part (review)
            if (allowed.isEmpty() || allowed.size != addresses.distinct().size) return@withContext null
            val matches = allowed.map { ready.matching(it, region) }
            BlockTargets(allowed, matches.flatten().distinctBy { it.id }, matches.all { it.isNotEmpty() })
        }
    }
    return targets
}
