package sh.hnet.messages.notify

import sh.hnet.messages.model.Addresses
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import sh.hnet.messages.MainActivity
import sh.hnet.messages.R
import sh.hnet.messages.contacts.People
import sh.hnet.messages.provider.MessageStore
import sh.hnet.messages.ui.components.formatAddress

/**
 * Conversations as the system knows them (SPEC §5.12, LOGIKA §9): every conversation with traffic gets a long-lived dynamic shortcut with its people – the system's Conversations section in notifications, launcher shortcuts – pushed when a message comes or goes, the newest ones kept within the system's limit. Its notification carries the shortcut's id and locus, so the system treats it as a conversation. Direct share and bubbles join it later (3b).
 */
object ConversationShortcuts {
    /** The launcher shortcut's icon, in dp: an adaptive icon's full square. */
    private const val ICON_DP = 108

    private const val PREFIX = "thread:"

    /** The share target's category in res/xml/shortcuts.xml. */
    private const val SHARE_TARGET = "sh.hnet.messages.SHARE_TARGET"

    fun id(threadId: Long): String = "$PREFIX$threadId"

    /** A conversation's title as its notification and shortcut show it: the one person's name, or a group's given names (the system takes the shortcut's label for the notification's title). */
    fun title(context: Context, people: People, participants: List<String>): String =
        if (participants.size == 1) {
            participants.single().let { people.of(it)?.name ?: formatAddress(context, it) }
        } else {
            participants.joinToString { people.of(it)?.let { p -> p.given ?: p.name } ?: formatAddress(context, it) }
        }

    /** Opens the app at [threadId]'s conversation, through the not exported entry (a shortcut starts it as the app). */
    fun intent(context: Context, threadId: Long): Intent = Intent(MainActivity.ACTION_OPEN_CONVERSATION)
        .setClassName(context, MainActivity.CONVERSATION_ENTRY)
        .putExtra(MainActivity.EXTRA_THREAD_ID, threadId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** Publishes (or refreshes) [threadId]'s shortcut; returns its id, or null when none could be made (the notification then goes without it). Blocking: off the main thread. */
    fun push(context: Context, store: MessageStore, people: People, threadId: Long, manyColors: Boolean): String? = try {
        val participants = store.participants(threadId)
        if (participants.isEmpty()) {
            null
        } else {
            val id = id(threadId)
            val names = participants.map { address -> people.of(address)?.name ?: formatAddress(context, address) }
            val persons = participants.mapIndexed { index, address ->
                val contact = people.of(address)
                Person.Builder().setName(names[index]).setKey(address).apply { contact?.let { setUri(it.uri.toString()) } }.build()
            }
            val px = (ICON_DP * context.resources.displayMetrics.density).toInt()
            // The system shows this icon also as the notification's: a group gets the group sign, not one of its people
            val first = participants.first()
            val bitmap = if (participants.size == 1) {
                MessageNotifications.avatarBitmap(context, people.of(first), first, manyColors, px, adaptive = true)
            } else {
                MessageNotifications.signBitmap(context, R.drawable.ic_group, px, adaptive = true)
            }
            val title = title(context, people, participants)
            val info = ShortcutInfo.Builder(context, id)
                .setShortLabel(title)
                .setLongLabel(names.joinToString(", "))
                .setIcon(Icon.createWithAdaptiveBitmap(bitmap))
                .setPersons(persons.toTypedArray())
                .setLongLived(true)
                .setLocusId(LocusId(id))
                // A conversation that can be written to is a direct share target too (SPEC §5.16; res/xml/shortcuts.xml)
                .setCategories(if (participants.all(Addresses::canReply)) setOf(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION, SHARE_TARGET) else setOf(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION))
                .setIntent(intent(context, threadId))
                .build()
            context.getSystemService(ShortcutManager::class.java).pushDynamicShortcut(info)
            id
        }
    } catch (e: Exception) {
        // A refused shortcut (rate limits, a launcher that fails) never stops the notification
        Log.w(TAG, "Couldn't publish a conversation's shortcut: ${e.javaClass.simpleName}")
        null
    }

    /**
     * Drops the shortcuts of conversations that are gone (all their messages deleted: the provider removes the thread), so the launcher and the system's Conversations don't open a dead one (LOGIKA §9). Blocking: off the main thread.
     */
    fun prune(context: Context, store: MessageStore) {
        try {
            val manager = context.getSystemService(ShortcutManager::class.java)
            // Cached ones too: a long-lived shortcut pushed out of the dynamic slots stays in the system's Conversations and the share sheet (review)
            val gone = manager.getShortcuts(ShortcutManager.FLAG_MATCH_DYNAMIC or ShortcutManager.FLAG_MATCH_CACHED).map { it.id }.distinct().filter { id ->
                val threadId = id.removePrefix(PREFIX).toLongOrNull() ?: return@filter false
                store.participants(threadId).isEmpty()
            }
            if (gone.isNotEmpty()) manager.removeLongLivedShortcuts(gone)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't drop shortcuts of gone conversations: ${e.javaClass.simpleName}")
        }
    }

    private const val TAG = "Shortcuts"
}
