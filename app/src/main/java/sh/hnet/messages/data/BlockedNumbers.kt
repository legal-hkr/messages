package sh.hnet.messages.data

import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.AddressKind
import sh.hnet.messages.phone.Region
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.BlockedNumberContract
import android.provider.BlockedNumberContract.BlockedNumbers as Columns
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import sh.hnet.messages.model.PhoneNumbers

/** One entry of the system's blocked list: as it was entered, and as the system normalized it (E.164, empty for a sender name). */
data class BlockedEntry(val id: Long, val number: String, val e164: String)

/** The system's blocked list as this app sees it. */
sealed interface BlockedState {
    data object Loading : BlockedState

    /** Not the default SMS app (or a user that can't block): the list can't be read or changed. */
    data object NoAccess : BlockedState

    data class Ready(val entries: List<BlockedEntry>) : BlockedState {
        /**
         * The entries that block [address], matched as the system matches (its `isBlocked`, checked in AOSP main on 1 Dec 2026): the address exactly as entered – a sender name too, letter case and all –, or its E.164 form read in [region], the network's country as the system reads it, equal to an entry's. Not the app's home-region reading: a national number the system can't place mustn't show as blocked (owner's test: Unblock shown, the SMS came through).
         */
        fun matching(address: String, region: String): List<BlockedEntry> {
            if (address.isBlank()) return emptyList()
            val e164 = e164(address, region)
            return entries.filter { it.number == address || (e164 != null && it.e164 == e164) }
        }
    }
}

/** [number] in E.164 for [region], as the system stores it beside a blocked number; null when it has none (a sender name). */
internal fun e164(number: String, region: String): String? = PhoneNumberUtils.formatNumberToE164(number, region)?.takeIf { it.isNotEmpty() }

/**
 * The system's blocked numbers (LOGIKA §10, SPEC §5.11), ported from Dialer: the list every app's blocking uses – Dialer's too –, readable and writable by the default SMS app; the system drops the SMS and MMS of its numbers before they reach the app. Observed while someone looks, and read again on [refresh] (the role may come or go without the list changing). Undo puts back exactly the rows that changed.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class BlockedNumbers(private val context: Context, scope: CoroutineScope) {
    private val changes = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        try {
            context.contentResolver.registerContentObserver(Columns.CONTENT_URI, true, observer)
        } catch (_: SecurityException) {
            // Not allowed to watch it: read on refresh
        }
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }

    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** The list, newest first. */
    val state: StateFlow<BlockedState> = merge(changes, refreshes).debounce(200).onStart { emit(Unit) }
        .mapLatest { read() }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), BlockedState.Loading)

    /** Reads the list again: on every return to a page that shows it, and after the role may have changed. */
    fun refresh() {
        refreshes.tryEmit(Unit)
    }

    /** The list's entries as they were entered, oldest first, for a backup; null when it can't be read (not the default SMS app). */
    suspend fun numbers(): List<String>? = withContext(Dispatchers.IO) { (read() as? BlockedState.Ready)?.entries?.map { it.number }?.asReversed() }

    private fun read(): BlockedState {
        // The user's side only; the role itself is checked by the provider, which refuses the query without it
        val user = try {
            BlockedNumberContract.canCurrentUserBlockNumbers(context)
        } catch (_: RuntimeException) {
            false
        }
        if (!user) return BlockedState.NoAccess
        return try {
            val list = ArrayList<BlockedEntry>()
            context.contentResolver.query(Columns.CONTENT_URI, arrayOf(Columns.COLUMN_ID, Columns.COLUMN_ORIGINAL_NUMBER, Columns.COLUMN_E164_NUMBER), null, null, "${Columns.COLUMN_ID} DESC")?.use { c ->
                while (c.moveToNext()) list += BlockedEntry(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty())
            }
            BlockedState.Ready(list)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            BlockedState.NoAccess
        }
    }

    /** Whether [number] is an emergency number: the system never blocks those, so neither does this app offer to. */
    fun isEmergency(number: String): Boolean = try {
        context.getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(number) == true
    } catch (_: RuntimeException) {
        false
    }

    /** The outcome of [block]: the rows added (what Undo takes off again), how many were on the list already or emergency numbers, and whether anything failed. */
    data class Blocked(val added: List<BlockedEntry>, val already: Int, val emergency: Int, val failed: Boolean)

    /** Adds [numbers] not on the list yet, emergency numbers left out; a sender name goes in as it is (the system matches it exactly). */
    suspend fun block(numbers: Collection<String>): Blocked = withContext(Dispatchers.IO) {
        val added = ArrayList<BlockedEntry>()
        var already = 0
        var failed = false
        var emergency = 0
        for (number in numbers.filter { it.isNotBlank() }.distinct()) {
            if (isEmergency(number)) {
                emergency++
                continue
            }
            try {
                if (BlockedNumberContract.isBlocked(context, number)) {
                    already++
                    continue
                }
                // The E.164 form read where the app reads the number, given to the system: left to itself it reads a national number in the network's country, and abroad "601234567" stays without one – its messages from "+48601234567" would come through while the app shows it blocked (review)
                val values = ContentValues().apply {
                    put(Columns.COLUMN_ORIGINAL_NUMBER, number)
                    if (Addresses.kind(number) == AddressKind.NUMBER) e164(number, PhoneNumbers.regionOf(number, Region.of(context)))?.let { put(Columns.COLUMN_E164_NUMBER, it) }
                }
                val row = context.contentResolver.insert(Columns.CONTENT_URI, values)
                if (row != null) added += BlockedEntry(ContentUris.parseId(row), number, "") else failed = true
            } catch (_: RuntimeException) {
                // Refused (no access, another user): the rest still go
                failed = true
            }
        }
        refresh()
        Blocked(added, already, emergency, failed)
    }

    /**
     * Takes [entries] off the list, row by row (a delete the system tells observers about, unlike its `unblock`); returns the numbers of the rows it took off, which Undo puts back as they were.
     */
    suspend fun unblock(entries: Collection<BlockedEntry>): List<String> = withContext(Dispatchers.IO) {
        val removed = ArrayList<String>()
        for (entry in entries.distinctBy { it.id }) {
            try {
                // The row by its id; changed meanwhile (an Undo re-inserted it under a new one): by its number as entered
                val deleted = context.contentResolver.delete(ContentUris.withAppendedId(Columns.CONTENT_URI, entry.id), null, null).takeIf { it > 0 }
                    ?: context.contentResolver.delete(Columns.CONTENT_URI, "${Columns.COLUMN_ORIGINAL_NUMBER}=?", arrayOf(entry.number))
                if (deleted > 0) removed += entry.number
            } catch (_: RuntimeException) {
                // Refused: it stays
            }
        }
        refresh()
        removed
    }
}
