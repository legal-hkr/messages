package sh.hnet.messages.model

/**
 * The list row's second line (SPEC §5.2.1): a state when the newest message is in one, else who wrote
 * and the beginning of what. Drafts, scheduled messages, reactions and one-time codes join it with
 * their stages.
 */
sealed interface Snippet {
    data object Sending : Snippet
    data object Failed : Snippet
    data object Queued : Snippet

    /** A received MMS not downloaded yet. */
    data object NotDownloaded : Snippet

    /**
     * @param who Who wrote: [Who.You], a group member ([Who.Member], by address), or nobody named in a one-to-one conversation
     * @param attachment The first attachment's kind when the message has one: its icon, and its name when there is no [text]
     */
    data class Content(val who: Who, val text: String, val attachment: AttachmentKind?) : Snippet
}

sealed interface Who {
    data object Nobody : Who
    data object You : Who
    data class Member(val address: String) : Who
}

object Snippets {
    fun of(message: Message, group: Boolean): Snippet {
        when (message.box) {
            Box.OUTBOX -> return Snippet.Sending
            Box.FAILED -> return Snippet.Failed
            Box.QUEUED -> return Snippet.Queued
            else -> Unit
        }
        if (message.pending != null) return Snippet.NotDownloaded
        val who = when {
            message.own -> Who.You
            group && message.sender != null -> Who.Member(message.sender)
            else -> Who.Nobody
        }
        val text = oneLine(message.text).ifEmpty { oneLine(message.subject.orEmpty()) }
        return Snippet.Content(who, text, message.attachments.firstOrNull()?.kind)
    }

    /** Line breaks and runs of spaces as one space: the row shows one line. */
    fun oneLine(text: String): String = text.trim().replace(WHITESPACE, " ")

    private val WHITESPACE = Regex("\\s+")
}
