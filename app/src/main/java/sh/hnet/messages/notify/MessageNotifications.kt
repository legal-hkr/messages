package sh.hnet.messages.notify

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import sh.hnet.messages.model.Codes
import sh.hnet.messages.ui.bubble.BubbleActivity
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.MessagesApplication
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.util.Size
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.net.toUri
import java.util.Locale
import sh.hnet.messages.MainActivity
import sh.hnet.messages.R
import sh.hnet.messages.contacts.People
import sh.hnet.messages.contacts.Person as Contact
import sh.hnet.messages.model.Addresses
import sh.hnet.messages.model.Avatars
import sh.hnet.messages.model.Box
import sh.hnet.messages.provider.MessageStore
import sh.hnet.messages.sms.Flash
import sh.hnet.messages.ui.flash.FlashActivity
import sh.hnet.messages.ui.components.AVATAR_PALETTE
import sh.hnet.messages.ui.components.formatAddress

/**
 * The app's notifications (SPEC §5.12, LOGIKA §9): one per conversation with its unread messages, a
 * conversation the system knows (its shortcut), with Reply and Mark as read; flash messages; not sent.
 * Bubbles come with 3b, one-time codes with 4a. Logs and notifications carry nothing but what the user sees.
 */
object MessageNotifications {
    const val CHANNEL_MESSAGES = "messages"
    const val CHANNEL_FAILED = "failed"
    const val CHANNEL_FLASH = "flash"

    /** The phone's problems that stop messages (LOGIKA §7: its memory full). */
    const val CHANNEL_PROBLEMS = "problems"
    private const val TAG_MEMORY = "memory"

    /** A flash message waiting for its window; its id is the message's. */
    private const val TAG_FLASH = "flash"

    /** The notification of a conversation is tagged so; its id is the thread's. */
    private const val TAG_CONVERSATION = "conversation"

    /** The one notification of MMS waiting for the app to download them (stages 1a–1b, LOGIKA D1): taken away at start. */
    private const val ID_MMS_WAITING = 1

    /** A reply to a call the provider refused. */
    private const val TAG_REPLY_NOT_SENT = "reply_not_sent"

    /** A conversation's message that couldn't be sent. */
    private const val TAG_NOT_SENT = "not_sent"

    /** The 1a–1b notification of MMS waiting for the app to download them: gone once they are taken. */
    fun cancelMmsWaiting(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID_MMS_WAITING)
    }

    /** A received SMS the provider wouldn't take. */
    private const val TAG_NOT_STORED = "not_stored"

    /** The group of notifications posted without sound or a pop-up. */
    private const val GROUP_SILENT = "silent"

    /** How many of a conversation's unread messages the notification shows. */
    private const val SHOWN_MESSAGES = 8

    /** A bubble's height when open, and its icon's size (the shortcut's adaptive icon). */
    private const val BUBBLE_HEIGHT_DP = 600
    private const val BUBBLE_ICON_PX = 216

    private const val AVATAR_DP = 56

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_MESSAGES, context.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_FAILED, context.getString(R.string.channel_failed), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_FLASH, context.getString(R.string.channel_flash), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_PROBLEMS, context.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_HIGH),
            ),
        )
    }

    /** Opens the app at [threadId]'s conversation. */
    fun openConversation(context: Context, threadId: Long): PendingIntent = PendingIntent.getActivity(
        context,
        threadId.toInt(),
        Intent().setClassName(context, MainActivity.CONVERSATION_ENTRY).setAction(MainActivity.ACTION_OPEN_CONVERSATION).putExtra(MainActivity.EXTRA_THREAD_ID, threadId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** A muted conversation (SPEC §5.10), or one in the Blocked folder (§5.11): its messages come, but nothing is notified. False when it can't be told. */
    suspend fun muted(app: MessagesApplication, threadId: Long): Boolean = runCatching {
        app.database.flags().get(Conversations.key(app.store.participants(threadId)))?.let { it.muted() || it.caught } == true
    }.getOrDefault(false)

    /**
     * Posts (or replaces) [threadId]'s notification with its unread received messages, oldest first, as a conversation the system knows (its long-lived shortcut, pushed first; its locus); removes it when nothing is unread any more. Actions: Reply (one person who can be answered; sent as any message, the reply then shown in the notification) and Mark as read. [alert] false updates it silently; [reply] adds the user's reply after the messages (posted right after it was sent, before they are marked read).
     */
    fun showConversation(context: Context, store: MessageStore, people: People, threadId: Long, manyColors: Boolean, alert: Boolean = true, reply: String? = null, replyBy: String? = null, expandBubble: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val participants = store.participants(threadId)
        val group = participants.size > 1
        val recent = store.messages(threadId, SHOWN_MESSAGES * 4, group).messages
        // Shown as a bubble on request (the menu's Show as bubble): the newest messages, read or not, one's own too (a conversation of sent messages alone has something to show; review)
        val unread = if (expandBubble) recent.filter { it.box == Box.INBOX || it.own }.takeLast(SHOWN_MESSAGES) else recent.filter { it.box == Box.INBOX && !it.read }.takeLast(SHOWN_MESSAGES)
        if (unread.isEmpty() && reply == null && !expandBubble) {
            // Nothing unread: the notification goes – but a bubble stays (it goes with its notification), its notification hidden
            if (!quietBubble(context, threadId)) manager.cancel(TAG_CONVERSATION, threadId.toInt())
            return
        }
        val shortcut = ConversationShortcuts.push(context, store, people, threadId, manyColors)
        val me = Person.Builder().setName(context.getString(R.string.label_you)).build()
        val persons = HashMap<String, Person>()
        fun person(address: String): Person = persons.getOrPut(address) {
            val contact = people.of(address)
            val name = contact?.name ?: formatAddress(context, address)
            Person.Builder().setName(name).setKey(address).apply {
                avatar(context, contact, address, manyColors)?.let { setIcon(Icon.createWithBitmap(it)) }
                contact?.let { setUri(it.uri.toString()) }
            }.build()
        }
        val style = Notification.MessagingStyle(me)
        if (group) {
            style.setGroupConversation(true)
            style.setConversationTitle(ConversationShortcuts.title(context, people, participants))
        }
        unread.forEach { message ->
            val text = message.text.ifBlank { message.subject ?: context.getString(if (message.pending != null) R.string.label_mms_message else R.string.label_attachment) }
            // One's own: no sender (the style's user)
            val by = if (message.own) null else person(message.sender ?: participants.firstOrNull() ?: "")
            style.addMessage(Notification.MessagingStyle.Message(text, message.date, by))
        }
        // The user's own reply: no sender (the style's user)
        // [replyBy]: "You (with Orange)" when it went with another SIM than the conversation's
        reply?.let { style.addMessage(Notification.MessagingStyle.Message(it, System.currentTimeMillis(), replyBy?.let { name -> Person.Builder().setName(name).build() })) }
        val builder = Notification.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(openConversation(context, threadId))
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alert || reply != null)
            .setShowWhen(true)
            .setWhen(unread.lastOrNull()?.date ?: System.currentTimeMillis())
            // Read messages shown for a bubble count nothing on the launcher's badge (review)
            .setNumber(if (expandBubble) 0 else unread.size)
        shortcut?.let { builder.setShortcutId(it).setLocusId(LocusId(it)) }
        // Silent also when posted anew (the old one dismissed, a new thread): the user's own reply never rings. The framework's way (NotificationCompat.setSilent's): a group that alerts only for its summary, which it never has
        if (!alert || reply != null) builder.setGroup(GROUP_SILENT).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        // Copy code first (SPEC §5.12, §5.14): the newest unread message's code, with the setting on
        if (!expandBubble && copyCodeOn(context)) {
            unread.asReversed().firstNotNullOfOrNull { if (it.own) null else Codes.find(it.text)?.code }?.let { code ->
                builder.addAction(copyCodeAction(context, threadId, code))
                // Ours only: the system's assistant may offer its own Copy beside it (review)
                builder.setAllowSystemGeneratedContextualActions(false)
            }
        }
        // Reply where a message can go: one person or a group, not a sender name (a group's reply is a group MMS, SPEC §5.6). It stays after a reply: more can follow
        if (participants.isNotEmpty() && participants.all { Addresses.canReply(it) }) builder.addAction(replyAction(context, threadId, participants.singleOrNull()))
        if (unread.isNotEmpty() && !expandBubble) builder.addAction(markReadAction(context, threadId))
        // A conversation that can be written to can be a bubble (SPEC §5.12; the system and the user decide whether it shows): the conversation in BubbleActivity; opened at once on the menu's request, its notification hidden then
        if (shortcut != null && participants.isNotEmpty() && participants.all { Addresses.canReply(it) }) {
            val icon = if (participants.size == 1) avatarBitmap(context, people.of(participants.first()), participants.first(), manyColors, BUBBLE_ICON_PX, adaptive = true) else signBitmap(context, R.drawable.ic_group, BUBBLE_ICON_PX, adaptive = true)
            builder.setBubbleMetadata(
                Notification.BubbleMetadata.Builder(BubbleActivity.pendingIntent(context, threadId), Icon.createWithAdaptiveBitmap(icon))
                    .setDesiredHeight(BUBBLE_HEIGHT_DP)
                    .setAutoExpandBubble(expandBubble)
                    .setSuppressNotification(expandBubble)
                    .build(),
            )
        }
        manager.notify(TAG_CONVERSATION, threadId.toInt(), builder.build())
    }

    /**
     * Whether the system lets [threadId]'s conversation bubble now: bubbles on for the phone, and the app's set to every conversation, or to chosen ones with this one chosen (its conversation channel; one the system doesn't know yet – no conversation notification so far – has none and isn't chosen). Read, never changed: the user sets it.
     */
    fun canBubble(context: Context, threadId: Long): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areBubblesEnabled()) return false
        return when (manager.bubblePreference) {
            NotificationManager.BUBBLE_PREFERENCE_ALL -> true
            NotificationManager.BUBBLE_PREFERENCE_SELECTED -> manager.getNotificationChannel(CHANNEL_MESSAGES, ConversationShortcuts.id(threadId))?.let { it.conversationId != null && it.canBubble() } == true
            else -> false
        }
    }

    /** Whether [threadId]'s conversation shows as a bubble now. */
    fun bubbled(context: Context, threadId: Long): Boolean = context.getSystemService(NotificationManager::class.java).activeNotifications
        .any { it.tag == TAG_CONVERSATION && it.id == threadId.toInt() && it.notification.flags and Notification.FLAG_BUBBLE != 0 }

    /**
     * Keeps a bubble when its conversation's notification would go (read, muted): the system removes a bubble with its notification, so the notification stays, hidden from the shade (`setSuppressNotification`), silent. False when the conversation isn't a bubble.
     */
    private fun quietBubble(context: Context, threadId: Long): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val active = manager.activeNotifications.firstOrNull { it.tag == TAG_CONVERSATION && it.id == threadId.toInt() } ?: return false
        val notification = active.notification
        if (notification.flags and Notification.FLAG_BUBBLE == 0) return false
        val meta = notification.bubbleMetadata ?: return false
        val intent = meta.intent ?: return false
        val icon = meta.icon ?: return false
        val quiet = Notification.BubbleMetadata.Builder(intent, icon).setDesiredHeight(BUBBLE_HEIGHT_DP).setSuppressNotification(true).build()
        val rebuilt = Notification.Builder.recoverBuilder(context, notification)
            .setBubbleMetadata(quiet)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_SILENT)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            .setNumber(0)
            .build()
        manager.notify(TAG_CONVERSATION, threadId.toInt(), rebuilt)
        return true
    }

    /** Reply (SPEC §5.12): the text typed in the notification, sent by [NotificationActions]; semantic, so the system and wearables know it. */
    private fun replyAction(context: Context, threadId: Long, address: String?): Notification.Action {
        val input = RemoteInput.Builder(NotificationActions.KEY_REPLY).setLabel(context.getString(R.string.action_reply)).build()
        // Mutable: the system adds the typed text; explicit, to the app's own receiver. The thread and the address are in its data, which a fill-in can't change
        val intent = PendingIntent.getBroadcast(context, threadId.toInt(), NotificationActions.intent(context, NotificationActions.ACTION_REPLY, threadId, address), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_send), context.getString(R.string.action_reply), intent)
            .addRemoteInput(input)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            .setAllowGeneratedReplies(true)
            .build()
    }

    /** The Copy code setting as stored (review: a cold start read the flow's initial value): read here, off the main thread as notifications are posted; on when it can't be read. */
    private fun copyCodeOn(context: Context): Boolean {
        val app = context.applicationContext as? MessagesApplication ?: return true
        return runCatching { runBlocking { withTimeoutOrNull(500) { app.preferences.copyCode.first() } } }.getOrNull() ?: true
    }

    /** Copy code (SPEC §5.14): the code to the clipboard, marked sensitive; the system confirms it. */
    private fun copyCodeAction(context: Context, threadId: Long, code: String): Notification.Action {
        val intent = PendingIntent.getBroadcast(context, threadId.toInt(), NotificationActions.intent(context, NotificationActions.ACTION_COPY_CODE, threadId, code = code), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_content_copy), context.getString(R.string.button_copy_code), intent).build()
    }

    /** Mark as read (SPEC §5.12), without opening the app. */
    private fun markReadAction(context: Context, threadId: Long): Notification.Action {
        val intent = PendingIntent.getBroadcast(context, threadId.toInt(), NotificationActions.intent(context, NotificationActions.ACTION_MARK_READ, threadId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_done), context.getString(R.string.action_mark_read), intent)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .build()
    }

    /** [threadId]'s notification goes; with [keepBubble] (read, muted) a bubble stays, its notification hidden. Without it (deleted, caught, moved) the bubble goes too. */
    fun cancelConversation(context: Context, threadId: Long, keepBubble: Boolean = true) {
        if (keepBubble && quietBubble(context, threadId)) return
        context.getSystemService(NotificationManager::class.java).cancel(TAG_CONVERSATION, threadId.toInt())
    }

    /** Every conversation's notification (Mark all as read); the others (not sent, flash) stay. */
    fun cancelAll(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // Bubbles stay, their notifications hidden, as when one conversation is read (review)
        manager.activeNotifications.filter { it.tag == TAG_CONVERSATION }.forEach { if (!quietBubble(context, it.id.toLong())) manager.cancel(it.tag, it.id) }
    }

    /**
     * A flash message waiting for its window (SPEC §5.3.9, the "Flash messages" channel): "Message from: (sender)" and its text; a tap opens the window. Taken away when the window shows it.
     */
    fun showFlash(context: Context, people: People, id: String, flash: Flash) {
        val name = if (flash.address.isBlank()) context.getString(R.string.label_unknown_sender) else people.of(flash.address)?.name ?: formatAddress(context, flash.address)
        val open = PendingIntent.getActivity(context, 0, FlashActivity.intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, CHANNEL_FLASH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.title_flash_from, name))
            .setContentText(flash.body)
            .setStyle(Notification.BigTextStyle().bigText(flash.body))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(TAG_FLASH, id.hashCode(), notification)
    }

    fun cancelFlash(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(TAG_FLASH, id.hashCode())
    }


        /** The phone's memory is full (LOGIKA §7: the system refused an SMS): said once until it is cleared, a tap opening the system's storage page. */
    fun showMemoryFull(context: Context) {
        val open = PendingIntent.getActivity(context, 0, Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, CHANNEL_PROBLEMS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.title_memory_full))
            .setContentText(context.getString(R.string.msg_memory_full))
            .setStyle(Notification.BigTextStyle().bigText(context.getString(R.string.msg_memory_full)))
            .setCategory(Notification.CATEGORY_ERROR)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(TAG_MEMORY, 0, notification)
    }

    fun cancelMemoryFull(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(TAG_MEMORY, 0)
    }

    /** A received SMS the provider wouldn't take (storage full, a broken database): its sender and text, so it isn't lost silently (LOGIKA D1). */
    fun showNotStored(context: Context, address: String, text: String) {
        val name = if (address.isBlank()) context.getString(R.string.label_unknown_sender) else formatAddress(context, address)
        val notification = Notification.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.title_not_stored, name))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(TAG_NOT_STORED, (address + text).hashCode(), notification)
    }

    /**
     * A message that couldn't be sent while its conversation wasn't on screen (SPEC §5.12, the "Not sent" channel): "Not sent to: (name)", "Tap to retry." – opening the conversation, where its bubble retries.
     */
    fun showNotSent(context: Context, people: People, threadId: Long, address: String) {
        val name = people.of(address)?.name ?: formatAddress(context, address)
        val notification = Notification.Builder(context, CHANNEL_FAILED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.title_not_sent_to, name))
            .setContentText(context.getString(R.string.msg_tap_to_retry))
            .setCategory(Notification.CATEGORY_ERROR)
            .setContentIntent(openConversation(context, threadId))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(TAG_NOT_SENT, threadId.toInt(), notification)
    }

    /** A reply to a declined call the provider wouldn't even keep: who it was for and its text, so it isn't lost silently. */
    fun showReplyNotSent(context: Context, address: String, text: String) = showReplyNotSent(context, listOf(address).filter { it.isNotEmpty() }, text)

    /** The same for several people (a group's reply, review: a group showed "Not sent to" with no one); none known: "Not sent". */
    fun showReplyNotSent(context: Context, addresses: List<String>, text: String) {
        val title = if (addresses.isEmpty()) context.getString(R.string.label_not_sent) else context.getString(R.string.title_not_sent_to, addresses.joinToString(", ") { formatAddress(context, it) })
        val notification = Notification.Builder(context, CHANNEL_FAILED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ERROR)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(TAG_REPLY_NOT_SENT, (addresses.joinToString(",") + text).hashCode(), notification)
    }

    fun cancelNotSent(context: Context, threadId: Long) {
        context.getSystemService(NotificationManager::class.java).cancel(TAG_NOT_SENT, threadId.toInt())
    }

    /**
     * The sender's avatar as the app draws it (Dialer's `CallNotifications.avatar`): the contact's photo,
     * else the letters on the contact's color; none for an address without a contact (the system draws its own).
     */
    private fun avatar(context: Context, contact: Contact?, address: String, manyColors: Boolean): Bitmap? {
        contact ?: return null
        val px = (AVATAR_DP * context.resources.displayMetrics.density).toInt()
        return avatarBitmap(context, contact, address, manyColors, px, adaptive = false)
    }

    /**
     * An avatar as a bitmap of [px]: the contact's photo, else its letters on its color, else (no contact) the person sign on the neutral container. [adaptive] fills the square edge to edge with the letters in its middle two thirds, for a launcher shortcut's mask; otherwise a circle.
     */
    /** A sign (the group's) on the neutral container, as [avatarBitmap] draws an address without a contact. */
    fun signBitmap(context: Context, icon: Int, px: Int, adaptive: Boolean): Bitmap {
        val bitmap = createBitmap(px, px)
        val canvas = Canvas(bitmap)
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.notification_secondary_container) }
        if (adaptive) canvas.drawRect(0f, 0f, px.toFloat(), px.toFloat(), background) else canvas.drawCircle(px / 2f, px / 2f, px / 2f, background)
        drawSign(context, canvas, icon, px, if (adaptive) px * 2 / 3 else px, R.color.notification_on_secondary_container)
        return bitmap
    }

    private fun drawSign(context: Context, canvas: Canvas, icon: Int, px: Int, inner: Int, tint: Int) {
        val sign = context.getDrawable(icon)?.mutate() ?: return
        val size = inner / 2
        sign.setTint(context.getColor(tint))
        sign.setBounds((px - size) / 2, (px - size) / 2, (px + size) / 2, (px + size) / 2)
        sign.draw(canvas)
    }

    fun avatarBitmap(context: Context, contact: Contact?, address: String, manyColors: Boolean, px: Int, adaptive: Boolean): Bitmap {
        contact?.let { c ->
            (c.largePhoto ?: c.photo)?.let { photo ->
                try {
                    val thumb = context.contentResolver.loadThumbnail(photo.toUri(), Size(px, px), null)
                    if (adaptive) {
                        // The mask keeps about the middle two thirds: the photo there, on its own color around
                        val square = createBitmap(px, px)
                        val canvas = Canvas(square)
                        canvas.drawColor(context.getColor(R.color.notification_secondary_container))
                        val inner = px * 2 / 3
                        val at = (px - inner) / 2f
                        canvas.drawBitmap(thumb.scale(inner, inner), at, at, null)
                        return square
                    }
                    val round = createBitmap(px, px)
                    val canvas = Canvas(round)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(thumb.scale(px, px), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
                    canvas.drawCircle(px / 2f, px / 2f, px / 2f, paint)
                    return round
                } catch (_: Exception) {
                    // Gone or unreadable: the letters stand in
                }
            }
        }
        val (fill, on) = when {
            contact == null -> R.color.notification_secondary_container to R.color.notification_on_secondary_container
            manyColors -> AVATAR_PALETTE[Avatars.color(contact.lookupKey)]
            else -> when (Avatars.tone(contact.lookupKey)) {
                0 -> R.color.notification_primary_container to R.color.notification_on_primary_container
                1 -> R.color.notification_secondary_container to R.color.notification_on_secondary_container
                else -> R.color.notification_tertiary_container to R.color.notification_on_tertiary_container
            }
        }
        val bitmap = createBitmap(px, px)
        val canvas = Canvas(bitmap)
        val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(fill) }
        if (adaptive) canvas.drawRect(0f, 0f, px.toFloat(), px.toFloat(), background) else canvas.drawCircle(px / 2f, px / 2f, px / 2f, background)
        // The adaptive icon's mask keeps about its middle two thirds
        val inner = if (adaptive) px * 2 / 3 else px
        if (contact == null) {
            drawSign(context, canvas, R.drawable.ic_person, px, inner, on)
            return bitmap
        }
        val letters = contact.initials ?: Avatars.initial(contact.name.ifBlank { address }, Locale.getDefault())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getColor(on)
            textAlign = Paint.Align.CENTER
            // As the app's avatar: two letters a little smaller
            textSize = inner * if (letters.length > 1) 0.36f else 0.42f
        }
        val baseline = px / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letters, px / 2f, baseline, paint)
        return bitmap
    }
}
