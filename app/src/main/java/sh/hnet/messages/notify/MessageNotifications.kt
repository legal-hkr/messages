package sh.hnet.messages.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.util.Size
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import java.util.Locale
import sh.hnet.messages.MainActivity
import sh.hnet.messages.R
import sh.hnet.messages.contacts.People
import sh.hnet.messages.contacts.Person as Contact
import sh.hnet.messages.model.Avatars
import sh.hnet.messages.model.Box
import sh.hnet.messages.provider.MessageStore
import sh.hnet.messages.ui.components.AVATAR_PALETTE
import sh.hnet.messages.ui.components.formatAddress

/**
 * The app's notifications (SPEC §5.12, LOGIKA §9): one per conversation with its unread messages.
 * Stage 1a posts them plain – tap opens the conversation; Reply, Mark as read, the conversation's
 * shortcut and bubbles come with stage 1b-2. Logs and notifications carry nothing but what the user sees.
 */
object MessageNotifications {
    const val CHANNEL_MESSAGES = "messages"
    const val CHANNEL_FAILED = "failed"

    /** The notification of a conversation is tagged so; its id is the thread's. */
    private const val TAG_CONVERSATION = "conversation"

    /** The one notification of MMS waiting for stage 2a (LOGIKA D1). */
    private const val ID_MMS_WAITING = 1

    /** A reply to a call the provider refused. */
    private const val TAG_REPLY_NOT_SENT = "reply_not_sent"

    /** A conversation's message that couldn't be sent. */
    private const val TAG_NOT_SENT = "not_sent"

    /** A received SMS the provider wouldn't take. */
    private const val TAG_NOT_STORED = "not_stored"

    /** How many of a conversation's unread messages the notification shows. */
    private const val SHOWN_MESSAGES = 8

    private const val AVATAR_DP = 56

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_MESSAGES, context.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_FAILED, context.getString(R.string.channel_failed), NotificationManager.IMPORTANCE_DEFAULT),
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

    /**
     * Posts (or replaces) [threadId]'s notification with its unread received messages, oldest first;
     * removes it when nothing is unread any more. [alert] false updates it silently.
     */
    fun showConversation(context: Context, store: MessageStore, people: People, threadId: Long, manyColors: Boolean, alert: Boolean = true) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val participants = store.participants(threadId)
        val group = participants.size > 1
        val unread = store.messages(threadId, SHOWN_MESSAGES * 4, group).messages.filter { it.box == Box.INBOX && !it.read }.takeLast(SHOWN_MESSAGES)
        if (unread.isEmpty()) {
            manager.cancel(TAG_CONVERSATION, threadId.toInt())
            return
        }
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
            style.setConversationTitle(participants.joinToString { people.of(it)?.let { p -> p.given ?: p.name } ?: formatAddress(context, it) })
        }
        unread.forEach { message ->
            val sender = message.sender ?: participants.firstOrNull() ?: ""
            val text = message.text.ifBlank { message.subject ?: context.getString(if (message.pending != null) R.string.label_mms_message else R.string.label_attachment) }
            style.addMessage(Notification.MessagingStyle.Message(text, message.date, person(sender)))
        }
        val notification = Notification.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(openConversation(context, threadId))
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alert)
            .setShowWhen(true)
            .setWhen(unread.last().date)
            .setNumber(unread.size)
            .build()
        manager.notify(TAG_CONVERSATION, threadId.toInt(), notification)
    }

    fun cancelConversation(context: Context, threadId: Long) {
        context.getSystemService(NotificationManager::class.java).cancel(TAG_CONVERSATION, threadId.toInt())
    }

    /** MMS came while the app can't download them yet (LOGIKA D1): kept, downloaded by stage 2a while the carrier still holds them. */
    fun showMmsWaiting(context: Context, count: Int) {
        val notification = Notification.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.title_mms_waiting, count))
            .setContentText(context.getString(R.string.msg_mms_waiting))
            .setStyle(Notification.BigTextStyle().bigText(context.getString(R.string.msg_mms_waiting)))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_MMS_WAITING, notification)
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
    fun showReplyNotSent(context: Context, address: String, text: String) {
        val notification = Notification.Builder(context, CHANNEL_FAILED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.title_not_sent_to, formatAddress(context, address)))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ERROR)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(TAG_REPLY_NOT_SENT, address.hashCode(), notification)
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
        (contact.largePhoto ?: contact.photo)?.let { photo ->
            try {
                return context.contentResolver.loadThumbnail(photo.toUri(), Size(px, px), null)
            } catch (_: Exception) {
                // Gone or unreadable: the letters stand in
            }
        }
        val (fill, on) = if (manyColors) {
            AVATAR_PALETTE[Avatars.color(contact.lookupKey)]
        } else {
            when (Avatars.tone(contact.lookupKey)) {
                0 -> R.color.notification_primary_container to R.color.notification_on_primary_container
                1 -> R.color.notification_secondary_container to R.color.notification_on_secondary_container
                else -> R.color.notification_tertiary_container to R.color.notification_on_tertiary_container
            }
        }
        val letters = contact.initials ?: Avatars.initial(contact.name.ifBlank { address }, Locale.getDefault())
        val bitmap = createBitmap(px, px)
        val canvas = Canvas(bitmap)
        canvas.drawCircle(px / 2f, px / 2f, px / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(fill) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getColor(on)
            textAlign = Paint.Align.CENTER
            // As the app's avatar: two letters a little smaller
            textSize = px * if (letters.length > 1) 0.36f else 0.42f
        }
        val baseline = px / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letters, px / 2f, baseline, paint)
        return bitmap
    }
}
