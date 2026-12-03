package sh.hnet.messages.model

/**
 * The list row's second line (SPEC §5.2.1): a state when the newest message is in one, else who wrote
 * and the beginning of what (a received one-time code masked), or a reaction. Scheduled messages join it with
 * their stage.
 */
sealed interface Snippet {
    data object Sending : Snippet
    data object Failed : Snippet
    data object Queued : Snippet

    /** A received MMS not downloaded yet. */
    data object NotDownloaded : Snippet

    /** A scheduled message waits (SPEC §5.2.1, §5.13): "Scheduled: Mon 8:00", the soonest. */
    data class Scheduled(val at: Long) : Snippet

    /** The conversation's unsent text: "Draft:" before it (SPEC §5.2.1). */
    data class Draft(val text: String) : Snippet

    /**
     * @param who Who wrote: [Who.You], a group member ([Who.Member], by address), or nobody named in a one-to-one conversation
     * @param attachment The first attachment's kind when the message has one: its icon, and its name when there is no [text]
     */
    data class Content(val who: Who, val text: String, val attachment: AttachmentKind?) : Snippet

    /** A reaction sent as text (SPEC §5.3.5): "Reaction ❤️ to “…”", or its removal; [who] as [Content]'s. Read from the newest message alone (its quote isn't looked up here). */
    data class Reacted(val who: Who, val emoji: String?, val quote: String, val removed: Boolean) : Snippet
}

sealed interface Who {
    data object Nobody : Who
    data object You : Who
    data class Member(val address: String) : Who
}

object Snippets {
    /** [draft] wins over everything but a failed message (SPEC §5.2.1). */
    fun of(message: Message, group: Boolean, draft: String? = null, scheduledAt: Long? = null): Snippet {
        if (message.box == Box.FAILED) return Snippet.Failed
        draft?.let(::oneLine)?.takeIf { it.isNotEmpty() }?.let { return Snippet.Draft(it) }
        when (message.box) {
            Box.OUTBOX -> return Snippet.Sending
            Box.QUEUED -> return Snippet.Queued
            else -> Unit
        }
        // After the states, before the content (LOGIKA §5)
        scheduledAt?.let { return Snippet.Scheduled(it) }
        if (message.pending != null) return Snippet.NotDownloaded
        val who = when {
            message.own -> Who.You
            group && message.sender != null -> Who.Member(message.sender)
            else -> Who.Nobody
        }
        if (!message.own && message.attachments.isEmpty() && message.subject == null) {
            Reactions.parse(message.text)?.let { return Snippet.Reacted(who, it.emoji, oneLine(it.quote), it.removed) }
        }
        // A received one-time code masked (SPEC §5.14): never more prominent than the rest of the line
        val text = oneLine(if (message.own) message.text else Codes.masked(message.text)).ifEmpty { oneLine(message.subject.orEmpty()) }
        return Snippet.Content(who, text, message.attachments.firstOrNull()?.kind)
    }

    /** Line breaks and runs of spaces as one space: the row shows one line. */
    fun oneLine(text: String): String = text.trim().replace(WHITESPACE, " ")

    private val WHITESPACE = Regex("\\s+")
}
