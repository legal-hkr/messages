package sh.hnet.messages.ui.newconversation

import android.app.Application
import android.util.Log
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.contacts.Directory
import sh.hnet.messages.contacts.Person
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Found
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.model.Recipient
import sh.hnet.messages.model.Search
import sh.hnet.messages.phone.Region

/**
 * A number typed in the field (SPEC §5.5): the first row, "Send to …", or "Enter the full number" while it can't be written to.
 *
 * @param display As the user's country writes it (once it is complete; as typed before)
 */
data class TypedNumber(val number: String, val display: String, val complete: Boolean)

/**
 * A recipient chosen as a chip (SPEC §5.5): the number written to, what the chip says (the contact's name, or the number as the user's country writes it), and the contact's id for its avatar (0: a typed number).
 */
data class Chosen(val number: String, val label: String, val contactId: Long)

/**
 * The page as shown.
 *
 * @param access Contacts may be read; without, only a typed number
 * @param contacts The phone has contacts with numbers (none: the phone keyboard opens, and a sentence says so)
 * @param people How each found contact is drawn, by contact id
 */
data class NewConversationState(
    val loaded: Boolean = false,
    val access: Boolean = true,
    val contacts: Boolean = false,
    val typed: TypedNumber? = null,
    val results: List<Found> = emptyList(),
    val people: Map<Long, Person> = emptyMap(),
)

/**
 * A new conversation (SPEC §5.5, board 08): the field "To" searches the contacts with numbers (names, nicknames, numbers, Polish marks ignored), read again when the contacts change; a typed number is offered first. Several recipients are chosen as chips ([chosen], kept when the process is ended), then Next.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class NewConversationViewModel(application: Application, private val handle: SavedStateHandle) : AndroidViewModel(application) {
    private val app = application as MessagesApplication

    /** What is typed in "To"; kept when the process is ended and the page restored. */
    @OptIn(SavedStateHandleSaveableApi::class)
    val query: TextFieldState by handle.saveable(saver = TextFieldState.Saver) { TextFieldState() }

    /** The recipients chosen so far, in their order; kept in the saved state as "number\u0001label\u0001contactId". */
    val chosen: StateFlow<List<Chosen>> = handle.getStateFlow(CHOSEN, ArrayList<String>())
        .map { saved -> saved.mapNotNull(::decode) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Adds a recipient (a number already chosen isn't added twice), and empties "To" for the next one. */
    fun add(number: String, label: String, contactId: Long) {
        val now = chosen.value
        // The same number written either way ("600 123 456", "+48 600 123 456") is one recipient (review)
        val region = Region.of(app)
        val key = { n: String -> PhoneNumbers.e164(n, region) ?: Addresses.key(n) }
        if (now.none { key(it.number) == key(number) }) handle[CHOSEN] = ArrayList(now.map(::encode) + encode(Chosen(number, label, contactId)))
        query.clearText()
    }

    fun remove(recipient: Chosen) {
        handle[CHOSEN] = ArrayList(chosen.value.filter { it != recipient }.map(::encode))
    }

    private fun encode(recipient: Chosen): String = "${recipient.number}\u0001${recipient.label}\u0001${recipient.contactId}"

    private fun decode(saved: String): Chosen? = saved.split('\u0001').takeIf { it.size == 3 }?.let { (number, label, id) -> Chosen(number, label, id.toLongOrNull() ?: 0) }

    /** Bumped when access to contacts is given here (the storage can't be watched without it). */
    private val reread = MutableStateFlow(0)

    /** The contacts and how each is drawn, by contact id; null until read. A sync's burst of changes is read once. */
    private val directory: StateFlow<Contacts?> = combine(app.people.changes.debounce(300).onStart { emit(Unit) }, reread, app.preferences.display.map { it.lastFirst }.distinctUntilChanged()) { _, _, lastFirst -> lastFirst }
        .mapLatest { lastFirst ->
            val entries = if (!app.people.hasAccess()) emptyList() else try {
                Directory.read(app, lastFirst)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Access taken back meanwhile, or a storage that fails: no contacts, a number can still be typed
                Log.w(TAG, "Couldn't read the contacts: ${e.javaClass.simpleName}")
                emptyList()
            }
            Contacts(entries.map { it.recipient }, entries.associate { it.recipient.contactId to it.person })
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<NewConversationState> = combine(snapshotFlow { query.text.toString() }, directory) { text, contacts ->
        // A number typed before the contacts are read is offered at once
        val region = Region.of(app)
        val results = contacts?.let { Search.find(it.recipients, text, PhoneNumbers.countryCode(region), PhoneNumbers.trunkPrefix(region)) }.orEmpty()
        NewConversationState(
            loaded = contacts != null,
            access = app.people.hasAccess(),
            contacts = contacts?.recipients?.isNotEmpty() == true,
            typed = typed(text),
            results = results,
            people = contacts?.people.orEmpty(),
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NewConversationState())

    /** The number in "To" as it is now, if it reads as one (for Go, which can't wait for [state]). */
    fun typedNow(): TypedNumber? = typed(query.text.toString())

    private fun typed(text: String): TypedNumber? = text.trim().takeIf { Search.isNumberQuery(it) }?.let { number ->
        val complete = PhoneNumbers.isComplete(number, Region.of(app))
        TypedNumber(number, if (complete) Region.display(app, number) else number, complete)
    }

    /** Access to contacts given on this page: read them. */
    fun accessChanged() {
        app.people.forget()
        reread.value++
    }

    private class Contacts(val recipients: List<Recipient>, val people: Map<Long, Person>)

    private companion object {
        const val TAG = "NewConversation"
        const val CHOSEN = "chosen"
    }
}
