package sh.hnet.messages.model

/**
 * A reaction sent as text by an iPhone or Google Messages (SPEC §5.3.5, W9): who, which emoji, and the message as it came (its key and text, for the Reactions sheet).
 *
 * @param reactor The address of who reacted
 */
data class Reaction(val reactor: String, val emoji: String, val key: String, val text: String, val date: Long)

/** A reaction's text read: added or [removed], the emoji (null for a removal that doesn't name it), and the quoted message. */
data class ParsedReaction(val emoji: String?, val quote: String, val removed: Boolean = false)

/**
 * Reactions sent as text (SPEC §5.3.5): the iPhone's and Google Messages' forms in English and Polish – "Liked “…”", "Reacted 😂 to “…”", "Removed a heart from “…”", "Polubiono „…”", "Zareagowano 😂 na „…”", "Usunięto … z „…”" – matched to the quoted message among the conversation's 100 before it (exact, or its beginning when the quote ends with "…"). A match is shown on that message's bubble instead of as a message; no match leaves it a message. Pure, tested on the JVM.
 */
object Reactions {
    /** The emoji of a verb, English and Polish. */
    private val VERBS = listOf(
        "Liked" to "👍", "Loved" to "❤️", "Disliked" to "👎", "Laughed at" to "😂", "Emphasized" to "‼️", "Emphasised" to "‼️", "Questioned" to "❓",
        "Polubiono" to "👍", "Pokochano" to "❤️", "Nie podoba się" to "👎", "Wyśmiano" to "😂", "Wyróżniono" to "‼️", "Zapytano" to "❓",
    )

    /** What a removal names, English and Polish, as its emoji. */
    private val REMOVED = listOf(
        "a like" to "👍", "a heart" to "❤️", "a dislike" to "👎", "a laugh" to "😂", "an exclamation" to "‼️", "an emphasis" to "‼️", "a question mark" to "❓",
        "polubienie" to "👍", "serce" to "❤️", "serduszko" to "❤️", "pokochanie" to "❤️", "niepodobanie" to "👎", "śmiech" to "😂", "wyróżnienie" to "‼️", "wykrzyknik" to "‼️", "znak zapytania" to "❓", "pytanie" to "❓",
    )

    /** The quote marks iPhones and Google Messages use: curly and straight double quotes, Polish „”, guillemets (not apostrophes: "James'" is no quote – review). */
    private const val OPEN = "“\"„«"
    private const val CLOSE = "”\"“»"

    private val REACTED = Regex("^(?:Reacted|Zareagowano)\\s+(\\S+)\\s+(?:to|na)$")
    private val REMOVED_FORM = Regex("^(?:Removed|Usunięto)\\s+(.+?)\\s+(?:from|z)$")
    private val SPACES = Regex("\\s+")

    /** [text] as a reaction, or null when it isn't one of the forms. */
    fun parse(text: String): ParsedReaction? {
        val t = text.trim()
        if (t.length < 4 || t.last() !in CLOSE) return null
        val start = t.indexOfFirst { it in OPEN }
        // A quote mark only at the very end opens nothing (review: "Screen is 27\"" crashed the list)
        if (start <= 0 || start >= t.length - 1) return null
        val head = t.substring(0, start).trim()
        val quote = t.substring(start + 1, t.length - 1)
        if (quote.isBlank()) return null
        VERBS.firstOrNull { (verb, _) -> head == verb }?.let { return ParsedReaction(it.second, quote) }
        // "Reacted 😂 to", "Zareagowano 😂 na" – an emoji, not any word ("Reacted badly to" is a sentence)
        REACTED.find(head)?.let { match -> return match.groupValues[1].takeIf { Emoji.onlyEmoji(it) }?.let { ParsedReaction(it, quote) } }
        // "Removed a heart from", "Removed 😂 from", "Usunięto serce z" – a known kind or an emoji, else no reaction (it would take off everything of theirs)
        REMOVED_FORM.find(head)?.let { match ->
            val what = match.groupValues[1].trim()
            val emoji = REMOVED.firstOrNull { it.first.equals(what, ignoreCase = true) }?.second ?: what.takeIf { Emoji.onlyEmoji(it) } ?: return null
            return ParsedReaction(emoji, quote, removed = true)
        }
        return null
    }

    /** Whether [quote] names [text]: the same words, or – a quote ending with "…" – its beginning. Spaces and line breaks counted as one. */
    fun quotes(quote: String, text: String): Boolean = exact(quote, text) || prefix(quote, text)

    private fun exact(quote: String, text: String): Boolean {
        val q = squeeze(quote)
        return q.isNotEmpty() && q == squeeze(text)
    }

    private fun prefix(quote: String, text: String): Boolean {
        val q = squeeze(quote)
        val cut = when {
            q.endsWith("…") -> q.dropLast(1)
            q.endsWith("...") -> q.dropLast(3)
            else -> return false
        }.trimEnd()
        return cut.isNotEmpty() && squeeze(text).startsWith(cut)
    }

    private fun squeeze(text: String): String = text.trim().replace(SPACES, " ")

    /** An emoji without its presentation selector: "❤" and "❤️" are one kind (review). */
    fun kind(emoji: String): String = emoji.replace("\uFE0F", "")

    /**
     * The conversation's messages with the reactions taken out and put on the messages they name: the messages left in order, the reactions by message key, every message taken for a message (its reactions, replaced ones and removals too – deleted with it), and each taken message's target (a search result opening one).
     */
    data class Applied(val messages: List<Message>, val reactions: Map<String, List<Reaction>>, val consumed: Map<String, List<String>> = emptyMap(), val targets: Map<String, String> = emptyMap())

    /**
     * [messages] (oldest first) with the reactions applied: a received text-only message that parses and names one of the [WINDOW] messages before it (not another reaction; the words exactly first, else a beginning) is a reaction of its sender – in a one-to-one conversation the conversation's [single] address, so its name is found –: one per person on a message (iPhones and Google Messages allow one: a newer one replaces theirs), a removal taking theirs of that kind off.
     */
    fun apply(messages: List<Message>, single: String?): Applied {
        val reactions = LinkedHashMap<String, MutableList<Reaction>>()
        val consumed = LinkedHashMap<String, MutableList<String>>()
        val targets = HashMap<String, String>()
        messages.forEachIndexed { index, message ->
            if (message.own || message.attachments.isNotEmpty() || message.pending != null || message.subject != null) return@forEachIndexed
            val parsed = parse(message.text) ?: return@forEachIndexed
            val reactor = single ?: message.sender ?: return@forEachIndexed
            val window = (index - 1 downTo maxOf(0, index - WINDOW)).map { messages[it] }.filter { it.key !in targets }
            val target = window.firstOrNull { exact(parsed.quote, it.text) } ?: window.firstOrNull { prefix(parsed.quote, it.text) } ?: return@forEachIndexed
            targets[message.key] = target.key
            consumed.getOrPut(target.key) { ArrayList() } += message.key
            val list = reactions.getOrPut(target.key) { ArrayList() }
            val emoji = parsed.emoji ?: return@forEachIndexed
            if (parsed.removed) {
                list.removeAll { it.reactor == reactor && kind(it.emoji) == kind(emoji) }
            } else {
                list.removeAll { it.reactor == reactor }
                list += Reaction(reactor, emoji, message.key, message.text, message.date)
            }
        }
        return Applied(messages.filter { it.key !in targets }, reactions.filterValues { it.isNotEmpty() }, consumed, targets)
    }

    /** How many messages before a reaction its quote is looked for in. */
    const val WINDOW = 100
}
