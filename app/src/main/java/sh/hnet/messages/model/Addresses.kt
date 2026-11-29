package sh.hnet.messages.model

import java.util.Locale

/** What kind of address a message has (SPEC §5.1, §5.3.8); the same reading as the diagnostics app's `Names.addressKind`. */
enum class AddressKind {
    /** No address at all (a broken message). */
    EMPTY,

    /** MMS's placeholder for the phone's own number in a message being sent. */
    SELF_TOKEN,
    EMAIL,

    /** A sender name ("mBank", "Orange"): a service that can't be answered. */
    NAME,

    /** Up to six digits, as carriers' and shops' services use ("8080"). */
    SHORT_CODE,
    NUMBER,
}

object Addresses {
    const val SELF_TOKEN = "insert-address-token"

    fun kind(address: String?): AddressKind {
        val a = address?.trim().orEmpty()
        return when {
            a.isEmpty() -> AddressKind.EMPTY
            a == SELF_TOKEN -> AddressKind.SELF_TOKEN
            '@' in a -> AddressKind.EMAIL
            a.any { it.isLetter() } -> AddressKind.NAME
            a.startsWith("+") || a.startsWith("00") -> AddressKind.NUMBER
            a.count { it.isDigit() } in 1..6 -> AddressKind.SHORT_CODE
            else -> AddressKind.NUMBER
        }
    }

    /** Whether one can write back: not to a sender name, nor to no address (SPEC §5.3.8). */
    fun canReply(address: String?): Boolean = kind(address) !in setOf(AddressKind.NAME, AddressKind.EMPTY)

    /** Whether a call makes sense: a full number only (short codes mostly can't be called, sender names never). */
    fun canCall(address: String?): Boolean = kind(address) == AddressKind.NUMBER

    /** A number's digits with its leading plus, without the separators people and carriers write ("+48 601-234-567" is "+48601234567"); other addresses as they are, in lower case. */
    fun key(address: String): String {
        val a = address.trim()
        return when (kind(a)) {
            AddressKind.NUMBER, AddressKind.SHORT_CODE -> buildString { a.forEachIndexed { i, c -> if (c.isDigit() || (c == '+' && i == 0)) append(c) } }
            else -> a.lowercase(Locale.ROOT)
        }
    }

    /** The last three digits a group member without a contact is told by ("…567", SPEC §5.6). */
    fun tail(address: String): String = "…" + address.filter { it.isDigit() }.takeLast(3)
}
