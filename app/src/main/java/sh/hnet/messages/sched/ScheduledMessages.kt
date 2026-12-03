package sh.hnet.messages.sched

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import java.util.Collections
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.data.Draft
import sh.hnet.messages.data.MessageMeta
import sh.hnet.messages.data.Scheduled
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.model.GroupSend
import sh.hnet.messages.model.MmsLimits
import sh.hnet.messages.model.OutgoingAttachment
import sh.hnet.messages.model.Schedule
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.phone.Sims
import sh.hnet.messages.ui.conversation.isMms
import sh.hnet.messages.ui.conversation.mmsSubject
import sh.hnet.messages.ui.conversation.mmsText
import sh.hnet.messages.ui.conversation.packs

/**
 * Scheduled messages (SPEC §5.13, LOGIKA §13): kept in the app's database, each with an exact alarm (`USE_EXACT_ALARM`, granted at install as Clock's: LOGIKA D3); at its time it goes the usual way – an SMS, an MMS, a group MMS or each person their own –, with the SIM chosen or the conversation's. One that comes late (the phone was off) goes at once and is marked "Sent late". What the provider refuses comes back as its conversation's draft, with "Not sent" – only that, never what went (review).
 *
 * Only the alarm's receiver sends on its own (inside its `goAsync`, review: a start's own sending could be frozen or killed midway after the row was taken); a start only sets the alarms again, a due one for now.
 */
class ScheduledMessages(private val app: MessagesApplication) {
    private val dao get() = app.database.scheduled()
    private val lock = Mutex()

    /** The files of messages being sent now: the start's tidy leaves them (review: it took a day-old scheduled MMS's files under its send). */
    private val inFlight: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** The attachment files in use by a send under way, for [OutgoingFiles.tidy]. */
    fun busyFiles(): Set<String> = synchronized(inFlight) { inFlight.toSet() }

    /** Keeps [scheduled] and sets its alarm; returns it with its id. */
    suspend fun add(scheduled: Scheduled): Scheduled {
        val id = dao.put(scheduled.copy(id = 0))
        val kept = scheduled.copy(id = id)
        arm(kept)
        return kept
    }

    /** Takes [id] off (Cancel, Edit): its alarm too. Returns what it was, for an Undo or the composer. */
    suspend fun remove(id: Long): Scheduled? = lock.withLock {
        val scheduled = dao.get(id) ?: return null
        dao.delete(id)
        disarm(id)
        scheduled
    }

    /** Puts back what [remove] took (Undo): its alarm again, for now when its time passed meanwhile. */
    suspend fun restore(scheduled: Scheduled) {
        dao.put(scheduled)
        arm(scheduled)
    }

    /** At start and after a reboot (alarms don't outlive one): every alarm set again – a due one for now, so the receiver sends it. */
    suspend fun resume() {
        runCatching { dao.all() }.getOrDefault(emptyList()).forEach(::arm)
    }

    /** The scheduled messages of the conversations [keys] (their people, [key]) go with them (a deleted conversation: review – they would bring it back). */
    suspend fun removeForKeys(keys: Set<String>) {
        if (keys.isEmpty()) return
        runCatching { dao.all() }.getOrDefault(emptyList()).filter { key(it) in keys }.forEach { remove(it.id) }
    }

    /** Sends [id] now – its alarm, or Send now –, once: taken off the list first, its files kept from the tidy until it is done. */
    suspend fun send(id: Long) {
        val scheduled = lock.withLock {
            val found = dao.get(id) ?: return
            dao.delete(id)
            disarm(id)
            found
        }
        val attached = runCatching { Json.decodeFromString<List<OutgoingAttachment>>(scheduled.attachments) }.getOrNull().orEmpty()
        val files = attached.map { it.file }.filter { it.isNotEmpty() }
        inFlight.addAll(files)
        try {
            deliver(scheduled, attached, late = System.currentTimeMillis() - scheduled.at > Schedule.LATE_MS)
        } finally {
            inFlight.removeAll(files.toSet())
        }
    }

    /** What didn't go: for whom, and its text, subject and attachments (the parts that went are left out). */
    private class Left(val people: List<String>, val text: String, val subject: String?, val attachments: List<OutgoingAttachment>)

    private suspend fun deliver(scheduled: Scheduled, attached: List<OutgoingAttachment>, late: Boolean) {
        val people = scheduled.recipients
        if (people.isEmpty()) return
        val subject = scheduled.subject.orEmpty()
        val threadNow = runCatching { app.store.threadFor(people.toSet()) }.getOrNull()
        // The limits of the SIM that will send (review: the system's default may be another carrier's)
        val subId = scheduled.subId ?: runCatching { app.sims.subIdWithoutAsking(people, threadNow) }.getOrNull()
        val limits = OutgoingFiles.limits(app, Sims.real(subId ?: android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId()))
        // The messages written, marked "Sent late" when it was
        val written = ArrayList<String>()
        val left = ArrayList<Left>()
        // One person's message: an SMS, or MMS by its content; each person on their own, a failure kept for them alone (review)
        suspend fun toOne(address: String) {
            try {
                if (isMms(scheduled.text, subject, attached, limits)) {
                    mms(app.store.threadFor(setOf(address)), listOf(address), scheduled, attached, limits, written)?.let { left += Left(listOf(address), it.text, it.subject, it.attachments) }
                } else if (app.sender.send(address, scheduled.text, scheduled.subId) { written += "sms:$it" } == null) {
                    left += Left(listOf(address), scheduled.text, scheduled.subject, emptyList())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't send a scheduled message: ${e.javaClass.simpleName}")
                left += Left(listOf(address), scheduled.text, scheduled.subject, attached)
            }
        }
        when (runCatching { GroupSend.valueOf(scheduled.mode) }.getOrDefault(GroupSend.ONE)) {
            GroupSend.ONE -> toOne(people.first())
            GroupSend.GROUP_MMS -> try {
                val to = runCatching { Sims.withoutOwn(app, people) }.getOrDefault(people)
                mms(threadNow ?: app.store.threadFor(people.toSet()), to, scheduled, attached, limits, written)?.let { left += Left(people, it.text, it.subject, it.attachments) }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't send a scheduled group MMS: ${e.javaClass.simpleName}")
                left += Left(people, scheduled.text, scheduled.subject, attached)
            }
            GroupSend.SEPARATE -> people.forEach { toOne(it) }
        }
        if (late) written.forEach { runCatching { app.meta.put(MessageMeta(lateKey(it), null, null)) } }
        left.forEach { keep(it) }
        // The files no draft took back
        val kept = left.flatMap { it.attachments }.mapTo(HashSet()) { it.file }
        attached.filter { it.file !in kept }.forEach { OutgoingFiles.remove(app, it) }
    }

    /** One MMS (or as many as the attachments need) to [to] of [threadId]; null when every one was written, else what didn't go (as the composer's Send keeps it: the text and subject only when the first didn't). */
    private suspend fun mms(threadId: Long, to: List<String>, scheduled: Scheduled, attached: List<OutgoingAttachment>, limits: MmsLimits, written: MutableList<String>): Left? {
        val text = mmsText(scheduled.text)
        val subjectText = mmsSubject(scheduled.subject.orEmpty())
        var keptText = ""
        var keptSubject: String? = null
        val kept = ArrayList<OutgoingAttachment>()
        packs(scheduled.text, scheduled.subject.orEmpty(), attached, limits).forEachIndexed { index, pack ->
            val first = index == 0
            val items = pack.map { attached[it] }
            val row = app.mmsSender.send(threadId, to, if (first) text else "", if (first) subjectText else null, items, scheduled.subId)
            if (row != null) {
                written += "mms:$row"
            } else {
                if (first) {
                    keptText = scheduled.text
                    keptSubject = subjectText
                }
                kept += items
            }
        }
        return if (keptText.isEmpty() && keptSubject == null && kept.isEmpty()) null else Left(to, keptText, keptSubject, kept)
    }

    /** What didn't go becomes the draft of its conversation, after a draft there and with its attachments too (review), and "Not sent" says so. */
    private suspend fun keep(left: Left) {
        runCatching {
            val threadId = app.store.threadFor(left.people.toSet())
            val draft = app.drafts.get(threadId)
            val text = listOfNotNull(draft?.text?.takeIf { it.isNotBlank() }, left.text.takeIf { it.isNotBlank() }).joinToString("\n")
            val before = draft?.attachments?.let { runCatching { Json.decodeFromString<List<OutgoingAttachment>>(it) }.getOrNull() }.orEmpty()
            val all = before + left.attachments
            app.drafts.put(Draft.of(threadId, text, left.people, left.subject ?: draft?.subject, if (all.isEmpty()) "" else Json.encodeToString(all)))
            left.people.forEach { MessageNotifications.showNotSent(app, app.people, threadId, it) }
        }.onFailure { Log.e(TAG, "Couldn't keep a scheduled message that didn't go: ${it.javaClass.simpleName}") }
    }

    // USE_EXACT_ALARM is granted at install (as Clock's); lint doesn't count it
    @SuppressLint("ScheduleExactAlarm", "MissingPermission")
    private fun arm(scheduled: Scheduled) {
        val at = maxOf(scheduled.at, System.currentTimeMillis())
        runCatching { app.getSystemService(AlarmManager::class.java)?.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(scheduled.id)) }
            .onFailure { Log.w(TAG, "Couldn't set a scheduled message's alarm: ${it.javaClass.simpleName}") }
    }

    private fun disarm(id: Long) {
        app.getSystemService(AlarmManager::class.java)?.cancel(pending(id))
    }

    private fun pending(id: Long): PendingIntent = PendingIntent.getBroadcast(
        app,
        id.toInt(),
        Intent(app, ScheduledReceiver::class.java).setAction(ScheduledReceiver.ACTION_SEND).setData("scheduled://$id".toUri()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val TAG = "Scheduled"

        /** The `message_meta` key that marks a message as sent late (Details: "Sent late"). */
        fun lateKey(messageKey: String) = "late:$messageKey"

        /** A scheduled message's conversation by its people, whatever thread the provider gives it now (review: a thread id goes stale). */
        fun key(scheduled: Scheduled) = Conversations.key(scheduled.recipients)
    }
}
