package sh.hnet.messages.ui.components

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import sh.hnet.messages.contacts.Person

/** Whether names are shown family name first (Settings › Appearance); provided by the shell. */
val LocalLastFirst = staticCompositionLocalOf { false }

/**
 * A conversation's name (SPEC §5.2.1): its one participant's contact name in the chosen order, else the number formatted for its country, else the sender name as it came; a group's members by their given names, joined by commas.
 */
fun conversationTitle(context: Context, addresses: List<String>, people: Map<String, Person>, lastFirst: Boolean): String {
    if (addresses.size <= 1) {
        val address = addresses.firstOrNull() ?: return ""
        return people[address]?.shownName(lastFirst) ?: formatAddress(context, address)
    }
    return addresses.joinToString(", ") { address -> people[address]?.let(::firstName) ?: formatAddress(context, address) }
}

/** A group member's given name, else the first word of the contact's name (SPEC §5.6). */
fun firstName(person: Person): String = person.given ?: person.name.substringBefore(' ')
