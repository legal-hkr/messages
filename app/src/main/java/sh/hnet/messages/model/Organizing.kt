package sh.hnet.messages.model

/** Keeping conversations in order (SPEC §5.2.2, §5.10). No Android, tested on the JVM. */
object Organizing {
    /** Pinned conversations at most (SPEC §5.2.2: a sixth asks to unpin one). */
    const val MAX_PINNED = 5

    /** Whether pinning [adding] more fits beside [pinned] already pinned. */
    fun canPin(pinned: Int, adding: Int): Boolean = pinned + adding <= MAX_PINNED
}

/** How long a conversation is muted (SPEC §5.3.1: 1 hour, 8 hours, 1 day, until turned off). */
enum class MuteFor(private val millis: Long?) {
    HOUR(60 * 60 * 1000L),
    EIGHT_HOURS(8 * 60 * 60 * 1000L),
    DAY(24 * 60 * 60 * 1000L),
    UNTIL_TURNED_OFF(null);

    /** Muted until then, from [now]; [Long.MAX_VALUE] for until turned off. */
    fun until(now: Long): Long = millis?.let { now + it } ?: Long.MAX_VALUE
}

/** What a swipe on a list row does (SPEC §5.2.3, Settings › Display): right archives and left deletes by default. In Archive, Archive brings the conversation back. */
enum class SwipeAction { ARCHIVE, DELETE, READ, OFF }
