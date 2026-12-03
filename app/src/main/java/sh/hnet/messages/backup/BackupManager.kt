package sh.hnet.messages.backup

import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import sh.hnet.messages.BuildConfig
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.ConversationFlags
import sh.hnet.messages.data.ConversationSim
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.data.Draft
import sh.hnet.messages.data.Scheduled
import sh.hnet.messages.mms.OutgoingFiles
import sh.hnet.messages.model.GroupSend
import sh.hnet.messages.model.Organizing
import sh.hnet.messages.model.OutgoingAttachment
import sh.hnet.messages.phone.Access
import sh.hnet.messages.phone.Sims
import sh.hnet.messages.sched.ScheduledMessages

/**
 * Backup and restore (LOGIKA §14, without the messages), as Dialer's: writes a file the user picked and reads one back. A restore replaces the settings and the blocking rules with the file's and adds the rest: its numbers to the system's blocked list; for the conversations this phone has (review: one that isn't here has no row to show a draft or a pin, and a catch kept for it caught its first message with every rule off) how they are kept, where one here has nothing set, and drafts, where one here has none; its scheduled messages – one whose time passed while it sat in the file comes back as its conversation's draft, if the conversation is here, rather than going at once. The work runs in the app's scope, so a recreated screen doesn't stop it halfway (review). Nothing is logged – least of all numbers or texts.
 */
class BackupManager(private val app: MessagesApplication, private val stamps: SharedPreferences) {
    private val resolver = app.contentResolver
    private val _lastBackup = MutableStateFlow(stamps.getLong(LAST_BACKUP, 0L).takeIf { it > 0 })

    /** When the last backup was saved on this phone; null before the first. Not a setting. */
    val lastBackup: StateFlow<Long?> = _lastBackup.asStateFlow()

    sealed interface Created {
        /** [withoutBlocked]: the blocked list couldn't be read (not the default SMS app), the file has none. */
        data class Saved(val fileName: String, val withoutBlocked: Boolean) : Created
        data class Failed(val fileName: String, val details: String) : Created
    }

    /** A picked file: checked ([check]), or not readable at all ([check] null, with [details]). */
    data class Picked(val fileName: String, val check: BackupCheck?, val details: String? = null)

    enum class Restored {
        /** Everything the backup had. */
        DONE,

        /** The settings and rules only: the blocked numbers, conversations, drafts and scheduled messages need the SMS role. */
        NO_ROLE,

        /** Some of the rest couldn't be added. */
        SOME_FAILED,

        /** The settings couldn't be written: nothing restored. */
        FAILED,
    }

    suspend fun create(uri: Uri): Created = app.appScope.async(Dispatchers.IO) { write(uri) }.await()

    private suspend fun write(uri: Uri): Created = withContext(Dispatchers.IO) {
        val fileName = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        try {
            val backup = snapshot()
            val text = Backup.encode(backup)
            // One a restore would refuse isn't written (review)
            if (text.length > MAX_BYTES) return@withContext Created.Failed(fileName, "Larger than ${MAX_BYTES / 1_048_576} MB")
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("No output")).use { it.write(text.toByteArray()) }
            val now = System.currentTimeMillis()
            stamps.edit { putLong(LAST_BACKUP, now) }
            _lastBackup.value = now
            Created.Saved(fileName, withoutBlocked = backup.blocked == null)
        } catch (e: IllegalArgumentException) {
            // A provider without the truncating mode
            Created.Failed(fileName, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: IOException) {
            Created.Failed(fileName, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            Created.Failed(fileName, e.javaClass.simpleName)
        } catch (e: OutOfMemoryError) {
            Created.Failed(fileName, e.javaClass.simpleName)
        }
    }

    /** Reads the picked file once and checks it; nothing changes yet. */
    suspend fun read(uri: Uri): Picked = withContext(Dispatchers.IO) {
        val fileName = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        try {
            val bytes = (resolver.openInputStream(uri) ?: throw IOException("No input")).use { input ->
                val read = input.readNBytes(MAX_BYTES + 1)
                if (read.size > MAX_BYTES) return@withContext Picked(fileName, BackupCheck.NotOurs("Larger than ${MAX_BYTES / 1_048_576} MB"))
                read
            }
            Picked(fileName, Backup.check(bytes.toString(Charsets.UTF_8)))
        } catch (e: IOException) {
            Picked(fileName, null, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            Picked(fileName, null, e.javaClass.simpleName)
        } catch (e: OutOfMemoryError) {
            Picked(fileName, null, e.javaClass.simpleName)
        }
    }

    /** Replaces the settings and rules with the backup's, then adds the rest (above); what failed of the rest is said, never undone. */
    suspend fun restore(backup: BackupFile): Restored = app.appScope.async(Dispatchers.IO) { restoring(backup) }.await()

    private suspend fun restoring(backup: BackupFile): Restored = withContext(Dispatchers.IO) {
        val s = backup.settings
        try {
            app.preferences.replace(Backup.display(s), Backup.sending(s), Backup.mms(s), s.copyCode ?: true, Backup.blockingRules(backup.rules))
        } catch (_: IOException) {
            return@withContext Restored.FAILED
        }
        val numbers = backup.blocked?.let(Backup::blockedNumbers).orEmpty()
        // The rest reads or writes the system's messages: the role's
        if (!Access.isDefaultSmsApp(app)) {
            val more = numbers.isNotEmpty() || backup.conversations.isNotEmpty() || backup.drafts.isNotEmpty() || backup.scheduled.isNotEmpty()
            return@withContext if (more) Restored.NO_ROLE else Restored.DONE
        }
        var failed = false
        if (numbers.isNotEmpty() && app.blocked.block(numbers).failed) failed = true
        app.blocked.refresh()
        // The conversations this phone has, by their people
        val here = runCatching { app.store.conversations().associate { Conversations.key(it.addresses) to it.threadId } }.getOrNull()
        if (here == null) return@withContext Restored.SOME_FAILED
        if (!attempt { conversations(backup.conversations, here) }) failed = true
        backup.drafts.forEach { if (!attempt { draft(it, here) }) failed = true }
        val waiting = runCatching { app.database.scheduled().all() }.getOrDefault(emptyList())
        backup.scheduled.forEach { if (!attempt { scheduled(it, waiting, here) }) failed = true }
        if (failed) Restored.SOME_FAILED else Restored.DONE
    }

    /** How the conversations [here] are kept, where one has nothing set (its own is newer); pins only up to the list's limit; a SIM only where none was chosen here and one with its slot and name is in the phone (review: one never in it showed as switched off). */
    private suspend fun conversations(list: List<BackupConversation>, here: Map<String, Long>) {
        val flags = app.database.flags()
        val sims = app.database.sims()
        val active = Sims.active(app)
        val kept = flags.all().associateBy { it.addresses }
        var pins = kept.values.count { it.pinned && it.addresses in here }
        for (c in list) {
            if (!Backup.plainKey(c.key) || c.key !in here) continue
            if (c.key !in kept) {
                val pinned = c.pinned && pins < Organizing.MAX_PINNED
                if (pinned) pins++
                // A catch needs its rule and its time (the folder's 30 days count from it)
                val caught = c.caughtBy?.takeIf { it.isNotBlank() && it.length <= MAX_REASON && it.none(Char::isISOControl) && c.caughtAt != null }
                val restored = ConversationFlags(c.key, pinned, c.archivedAt, c.mutedUntil, caught, if (caught != null) c.caughtAt else null, c.notSpam)
                if (!restored.empty) flags.put(restored)
            }
            val sim = c.sim?.let { s -> active.firstOrNull { it.slot == s.slot && it.name == s.name } } ?: continue
            if (sims.get(c.key) == null) sims.put(ConversationSim(c.key, sim.subId, sim.slot, sim.name))
        }
    }

    /** A draft, for a conversation [here] that has none. */
    private suspend fun draft(d: BackupDraft, here: Map<String, Long>) {
        if (!Backup.plainAddresses(d.addresses)) return
        if (d.text.isBlank() && d.subject.isNullOrBlank() && d.attachments.isEmpty()) return
        val threadId = here[Conversations.key(d.addresses)] ?: return
        if (app.drafts.get(threadId) != null) return
        val attachments = files(threadId, d.attachments)
        app.drafts.put(Draft(threadId, d.text, d.updatedAt.takeIf { it > 0 } ?: System.currentTimeMillis(), d.addresses.joinToString("\n"), d.subject, encoded(attachments)))
    }

    /** A scheduled message, unless the same one waits already; one whose time passed becomes the draft of its conversation [here] (after a draft there, as a scheduled message that didn't go), once (review: the same file twice added it again). */
    private suspend fun scheduled(s: BackupScheduled, waiting: List<Scheduled>, here: Map<String, Long>) {
        if (!Backup.plainAddresses(s.addresses)) return
        val mode = Backup.mode(s.mode) ?: return
        val key = Conversations.key(s.addresses)
        if (waiting.any { ScheduledMessages.key(it) == key && it.at == s.at && it.text == s.text }) return
        if (s.at > System.currentTimeMillis()) {
            // A message to be sent makes its conversation, as any send does
            val threadId = here[key] ?: app.store.threadFor(s.addresses.toSet())
            val subId = s.sim?.let { sim -> Sims.active(app).firstOrNull { it.slot == sim.slot && it.name == sim.name }?.subId }
            val attachments = files(threadId, s.attachments)
            app.scheduled.add(Scheduled(threadId = threadId, addresses = s.addresses.joinToString("\n"), mode = mode.name, text = s.text, subject = s.subject, attachments = encoded(attachments), at = s.at, subId = subId, createdAt = s.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis()))
            return
        }
        val threadId = here[key] ?: return
        if (s.text.isBlank() && s.subject.isNullOrBlank() && s.attachments.isEmpty()) return
        // Restored once already (the same file twice): remembered by what it was
        val mark = "$key|${s.at}|${s.createdAt}|${s.text.hashCode()}"
        val marks = stamps.getStringSet(RESTORED_LATE, emptySet()).orEmpty()
        if (mark in marks) return
        val draft = app.drafts.get(threadId)
        val before = draft?.attachments?.let { runCatching { Json.decodeFromString<List<OutgoingAttachment>>(it) }.getOrNull() }.orEmpty()
        val text = listOfNotNull(draft?.text?.takeIf { it.isNotBlank() }, s.text.takeIf { it.isNotBlank() }).joinToString("\n")
        val attachments = before + files(threadId, s.attachments)
        app.drafts.put(Draft.of(threadId, text, s.addresses, draft?.subject ?: s.subject, encoded(attachments)))
        stamps.edit { putStringSet(RESTORED_LATE, marks + mark) }
    }

    /** The backup's attachments as files in [threadId]'s folder of attachments; one that can't be read or written is left out. */
    private fun files(threadId: Long, list: List<BackupAttachment>): List<OutgoingAttachment> {
        if (list.isEmpty()) return emptyList()
        val limits = OutgoingFiles.limits(app, android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId())
        val dir = OutgoingFiles.dir(app, threadId).apply { mkdirs() }
        return list.mapNotNull { a ->
            val kind = Backup.kind(a.kind) ?: return@mapNotNull null
            val bytes = runCatching { Base64.decode(a.data, Base64.DEFAULT) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val id = UUID.randomUUID().toString()
            val written = runCatching { File(dir, id).writeBytes(bytes) }.isSuccess
            if (!written) return@mapNotNull null
            // The name as shown: no folders, no control characters
            val name = a.name.substringAfterLast('/').filterNot { it.isISOControl() }.take(MAX_NAME).ifBlank { id }
            OutgoingAttachment(id, kind, a.contentType.take(MAX_NAME), name, bytes.size.toLong(), scaled = a.scaled, tooLarge = bytes.size > limits.budget, file = "$threadId/$id", width = a.width, height = a.height, durationMs = a.durationMs, voice = a.voice)
        }
    }

    private fun encoded(list: List<OutgoingAttachment>): String = if (list.isEmpty()) "" else Json.encodeToString(list)

    private suspend fun snapshot(): BackupFile {
        val p = app.preferences
        val sims = Sims.active(app)
        val flags = app.database.flags().all().associateBy { it.addresses }
        val chosen = app.database.sims().observeAll().first().associateBy { it.addresses }
        val conversations = (flags.keys + chosen.keys).map { key ->
            val f = flags[key]
            val sim = chosen[key]?.let { BackupSim(it.slot, it.name) }?.takeIf { it.slot > 0 && it.name.isNotBlank() }
            BackupConversation(key, f?.pinned == true, f?.archivedAt, f?.mutedUntil, f?.caughtBy, f?.caughtAt, f?.notSpam == true, sim)
        }
        val drafts = app.drafts.all().filter { it.recipients.isNotEmpty() && (it.text.isNotBlank() || !it.subject.isNullOrBlank() || it.attachments.isNotEmpty()) }.map {
            BackupDraft(it.recipients, it.text, it.subject, it.updatedAt, attachments(it.attachments))
        }
        val scheduled = app.database.scheduled().all().filter { it.recipients.isNotEmpty() }.map { s ->
            val mode = runCatching { GroupSend.valueOf(s.mode) }.getOrDefault(GroupSend.ONE)
            val sim = s.subId?.let { id -> sims.firstOrNull { it.subId == id } }?.let { BackupSim(it.slot, it.name) }
            BackupScheduled(s.recipients, Backup.name(mode), s.text, s.subject, s.at, sim, s.createdAt, attachments(s.attachments))
        }
        return BackupFile(
            appVersion = BuildConfig.VERSION_NAME.removePrefix("v"),
            appVersionCode = BuildConfig.VERSION_CODE.toLong(),
            createdAt = Instant.now().toString(),
            settings = Backup.settingsOf(p.display.first(), p.sending.first(), p.mms.first(), p.copyCode.first()),
            rules = Backup.rulesOf(p.blocking.first()),
            blocked = app.blocked.numbers(),
            conversations = conversations,
            drafts = drafts,
            scheduled = scheduled,
        )
    }

    /** A draft's or scheduled message's attachments with their files; one too large to send, missing or over [MAX_ATTACHMENT] stays out (a draft keeps its text). */
    private fun attachments(json: String): List<BackupAttachment> {
        if (json.isBlank()) return emptyList()
        val list = runCatching { Json.decodeFromString<List<OutgoingAttachment>>(json) }.getOrNull().orEmpty()
        return list.mapNotNull { a ->
            if (a.tooLarge || a.file.isEmpty()) return@mapNotNull null
            val file = OutgoingFiles.file(app, a)
            if (!file.isFile || file.length() > MAX_ATTACHMENT) return@mapNotNull null
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@mapNotNull null
            BackupAttachment(Backup.name(a.kind), a.contentType, a.name, a.scaled, a.width, a.height, a.durationMs, a.voice, Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
    }

    /** Runs one part of a restore; false when it failed (the rest goes on). */
    private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** The name the picker shows for [uri]; null when its provider doesn't say. Never logged. */
    private fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val LAST_BACKUP = "last_backup"

        /** Scheduled messages a restore turned into drafts, so the same file again doesn't add them twice. */
        const val RESTORED_LATE = "restored_late"

        /** Far above any real backup: settings, rules and a few drafts with pictures of an MMS's size. */
        const val MAX_BYTES = 64 * 1_048_576

        /** An attachment kept in the file: an MMS's worth and some (a carrier's limit is 300 KB to 1 MB). */
        const val MAX_ATTACHMENT = 4L * 1_048_576
        const val MAX_NAME = 255
        const val MAX_REASON = 200
    }
}
