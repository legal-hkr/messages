package sh.hnet.messages.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A bubble's place in its group: the group's corners are drawn from it (SPEC §4.1). */
enum class GroupPosition {
    SINGLE, FIRST, MIDDLE, LAST;

    val startsGroup: Boolean get() = this == SINGLE || this == FIRST
    val endsGroup: Boolean get() = this == SINGLE || this == LAST
}

/** One row of the conversation: a day separator or a message. */
sealed interface ConversationItem {
    val key: String

    data class Day(val day: LocalDate) : ConversationItem {
        override val key: String get() = "day:$day"
    }

    /**
     * @param showSender A received message that opens its group in a group conversation: the sender's name above it and the avatar's lane
     */
    data class Bubble(val message: Message, val position: GroupPosition, val showSender: Boolean) : ConversationItem {
        override val key: String get() = message.key
    }
}

/** How the conversation's messages are laid out (SPEC §4.1): groups of bubbles and day separators. No Android, tested on the JVM. */
object ConversationLayout {
    /** A message joins the previous one's group when it comes less than this later (owner, 29 Nov 2026: three minutes). */
    const val GROUP_WINDOW_MS = 3 * 60 * 1000L

    /**
     * The rows for [messages] in time order, oldest first: a separator before each day's first message,
     * then the bubbles with their group positions. [group] tells whether the conversation has several
     * participants (received bubbles then show who sent them).
     */
    fun items(messages: List<Message>, zone: ZoneId, group: Boolean): List<ConversationItem> {
        val out = ArrayList<ConversationItem>(messages.size + 8)
        var previousDay: LocalDate? = null
        messages.forEachIndexed { index, message ->
            val day = dayOf(message.date, zone)
            if (day != previousDay) {
                out.add(ConversationItem.Day(day))
                previousDay = day
            }
            val joinsPrevious = index > 0 && joins(messages[index - 1], message, zone, group)
            val joinedByNext = index < messages.lastIndex && joins(message, messages[index + 1], zone, group)
            val position = when {
                joinsPrevious && joinedByNext -> GroupPosition.MIDDLE
                joinsPrevious -> GroupPosition.LAST
                joinedByNext -> GroupPosition.FIRST
                else -> GroupPosition.SINGLE
            }
            out.add(ConversationItem.Bubble(message, position, showSender = group && !message.own && position.startsGroup))
        }
        return out
    }

    /**
     * Whether [next] continues [previous]'s group: the same sender, both settled, the same day, less than [GROUP_WINDOW_MS] apart. In a one-to-one conversation every received message is the one participant's (an MMS carries no sender there).
     */
    fun joins(previous: Message, next: Message, zone: ZoneId, group: Boolean): Boolean =
        previous.settled && next.settled &&
            previous.own == next.own &&
            (previous.own || !group || previous.sender?.let(Addresses::key) == next.sender?.let(Addresses::key)) &&
            next.date - previous.date in 0 until GROUP_WINDOW_MS &&
            dayOf(previous.date, zone) == dayOf(next.date, zone)

    fun dayOf(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
}
