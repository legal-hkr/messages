package sh.hnet.messages.share

import kotlinx.serialization.Serializable

/** One shared file: its address (another app's content://, read with the permission that came with it, or this app's own MMS part when forwarding), its type and its name when known. */
@Serializable
data class SharedItem(val uri: String, val type: String? = null, val name: String? = null)

/**
 * What came to be sent (SPEC §5.16): shared into the app by another app (text, links, pictures, videos, files), or a message forwarded (§5.3.6). It goes into a conversation's composer – the text into the field after its draft, the files as attachments –, never sent by itself. Serializable: it rides in the pages' keys, so it outlives the process and stays with its own window (review).
 */
@Serializable
data class Shared(val text: String?, val items: List<SharedItem>) {
    val empty: Boolean get() = text.isNullOrBlank() && items.isEmpty()
}
