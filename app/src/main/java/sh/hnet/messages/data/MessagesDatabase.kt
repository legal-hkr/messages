package sh.hnet.messages.data

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.flow.Flow
import sh.hnet.messages.model.Addresses

/**
 * A conversation's unsent text (LOGIKA §3.3, D7): kept here, not as the provider's draft, whose triggers would move the thread to the top with "now" in every messaging app.
 */
@Entity(tableName = "draft")
data class Draft(
    @PrimaryKey val threadId: Long,
    val text: String,
    val updatedAt: Long,
    val addresses: String = "",
    /** The MMS's subject, when one was added (version 3). */
    val subject: String? = null,
    /** The attachments (version 3): [sh.hnet.messages.model.OutgoingAttachment]s as JSON, their files in the conversation's folder of attachments. */
    @ColumnInfo(defaultValue = "") val attachments: String = "",
) {
    /** The conversation's participants, kept with the draft: the provider removes a thread without messages (its draft-only thread too), and they find it again. */
    val recipients: List<String> get() = addresses.split('\n').filter { it.isNotBlank() }

    companion object {
        fun of(threadId: Long, text: String, recipients: List<String>, subject: String? = null, attachments: String = "") =
            Draft(threadId, text, System.currentTimeMillis(), recipients.joinToString("\n"), subject, attachments)
    }
}

/**
 * An SMS being sent (LOGIKA §6): which try it is and how far its parts got, so the radio's answers of an earlier try are ignored, and a message counts as sent or delivered only when all its parts have said so – whatever order they answer in.
 *
 * @param smsId The message's row in the provider
 * @param attempt This try's number; the answers carry it
 */
@Entity(tableName = "sending")
data class Sending(@PrimaryKey val smsId: Long, val attempt: Int, val parts: Int, val sent: Int = 0, val delivered: Int = 0)

/**
 * What the provider doesn't keep about a message (LOGIKA §3.4): why it wasn't sent.
 *
 * @param key The message's key ("sms:12")
 * @param failure The kind of failure ([SendFailure]'s name), shown in the message's details
 * @param code The carrier's or the radio's error code, when one came
 */
@Entity(tableName = "message_meta")
data class MessageMeta(@PrimaryKey val key: String, val failure: String?, val code: Int?)

/**
 * A message to be sent later (SPEC §5.13, LOGIKA §13): kept here, not in the provider – other apps would show it as a draft or as sent –, until its exact alarm sends it the usual way.
 *
 * @param addresses The conversation's people, a line each
 * @param mode How it goes: one person, one group MMS, or each their own (`GroupSend`), as the composer said when it was scheduled
 * @param subId The SIM chosen then, or null for the conversation's own at the time
 * @param attachments [sh.hnet.messages.model.OutgoingAttachment]s as JSON, their files in the conversation's folder of attachments
 */
@Entity(tableName = "scheduled")
data class Scheduled(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: Long,
    val addresses: String,
    val mode: String,
    val text: String,
    val subject: String? = null,
    val attachments: String = "",
    val at: Long,
    val subId: Int? = null,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val recipients: List<String> get() = addresses.split('\n').filter { it.isNotBlank() }
}

@Dao
interface ScheduledDao {
    @Query("SELECT * FROM scheduled ORDER BY at")
    fun observeAll(): Flow<List<Scheduled>>

    @Query("SELECT * FROM scheduled ORDER BY at")
    suspend fun all(): List<Scheduled>

    @Query("SELECT * FROM scheduled WHERE id = :id")
    suspend fun get(id: Long): Scheduled?

    @Upsert
    suspend fun put(scheduled: Scheduled): Long

    @Query("DELETE FROM scheduled WHERE id = :id")
    suspend fun delete(id: Long): Int
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM draft")
    fun observeAll(): Flow<List<Draft>>

    @Query("SELECT * FROM draft WHERE threadId = :threadId")
    suspend fun get(threadId: Long): Draft?

    @Query("SELECT * FROM draft")
    suspend fun all(): List<Draft>

    @Upsert
    suspend fun put(draft: Draft)

    @Query("DELETE FROM draft WHERE threadId = :threadId")
    suspend fun delete(threadId: Long)
}

@Dao
interface SendingDao {
    @Query("SELECT * FROM sending WHERE smsId = :smsId")
    suspend fun get(smsId: Long): Sending?

    @Upsert
    suspend fun put(sending: Sending)

    @Query("DELETE FROM sending WHERE smsId IN (:ids)")
    suspend fun delete(ids: List<Long>)
}

@Dao
interface MessageMetaDao {
    @Query("SELECT * FROM message_meta WHERE `key` = :key")
    suspend fun get(key: String): MessageMeta?

    @Upsert
    suspend fun put(meta: MessageMeta)

    @Query("DELETE FROM message_meta WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM message_meta WHERE `key` IN (:keys)")
    suspend fun deleteAll(keys: List<String>)

    /** The states of received MMS not downloaded yet (`mms-download:<row>`, [sh.hnet.messages.mms.MmsDownloads.KEY_PREFIX]), for their bubbles. */
    @Query("SELECT * FROM message_meta WHERE `key` LIKE 'mms-download:%'")
    fun observeMms(): Flow<List<MessageMeta>>

    /** The states of MMS being sent (`mms-send:<row>`, [sh.hnet.messages.mms.MmsSender.KEY_PREFIX]), for their bubbles. */
    @Query("SELECT * FROM message_meta WHERE `key` LIKE 'mms-send:%'")
    fun observeSends(): Flow<List<MessageMeta>>

    /** How many MMS, sent or downloaded, wait for mobile data ([sh.hnet.messages.mms.DataWatch]). */
    @Query("SELECT COUNT(*) FROM message_meta WHERE (`key` LIKE 'mms-send:%' OR `key` LIKE 'mms-download:%') AND failure = 'WAITING_FOR_DATA'")
    suspend fun waitingForData(): Int
}

/**
 * The SIM a conversation sends with, as the user chose it (SPEC §5.4.5, LOGIKA §3.4): by the conversation's address set ([Conversations.key]), so it outlives the thread (deleted and made again); the subscription id, and the slot and name to find the SIM again with another id. [goneNoticed]: the card "(Play) is gone" was shown for its absence, once (SPEC §5.18).
 */
@Entity(tableName = "conversation_sim")
data class ConversationSim(@PrimaryKey val addresses: String, val subId: Int, val slot: Int, val name: String, val goneNoticed: Boolean = false)

@Dao
interface ConversationSimDao {
    @Query("SELECT * FROM conversation_sim WHERE addresses = :addresses")
    suspend fun get(addresses: String): ConversationSim?

    @Query("SELECT * FROM conversation_sim WHERE addresses = :addresses")
    fun observe(addresses: String): Flow<ConversationSim?>

    @Upsert
    suspend fun put(sim: ConversationSim)

    /** Marks the card for [subId]'s absence seen or not, only while that SIM is still the remembered one. */
    @Query("UPDATE conversation_sim SET goneNoticed = :noticed WHERE addresses = :addresses AND subId = :subId")
    suspend fun setGoneNoticed(addresses: String, subId: Int, noticed: Boolean)

    /** The same by the gone SIM's name (the screen knows only that). */
    @Query("UPDATE conversation_sim SET goneNoticed = :noticed WHERE addresses = :addresses AND name = :name")
    suspend fun setGoneNoticedByName(addresses: String, name: String, noticed: Boolean)

    @Query("SELECT * FROM conversation_sim")
    fun observeAll(): Flow<List<ConversationSim>>

    /** Settings › Reset: the SIM chosen per conversation goes too (SPEC §5.17.9). */
    @Query("DELETE FROM conversation_sim")
    suspend fun deleteAll()
}

/**
 * How a conversation is kept (SPEC §5.10): pinned, archived, muted – by its address set ([Conversations.key]), as its SIM, so it outlives its thread. [archivedAt]: archived as of then, so a message after it brings the conversation back to the list (SPEC §5.10) without anyone watching for it; [mutedUntil]: no notifications until then ([ConversationFlags.FOREVER]: until turned off). A row with nothing set is removed.
 */
@Entity(tableName = "conversation_flags")
data class ConversationFlags(
    @PrimaryKey val addresses: String,
    val pinned: Boolean = false,
    val archivedAt: Long? = null,
    val mutedUntil: Long? = null,
    /** The rule that put it in the Blocked folder (`RuleReason.encode`), null when it isn't there (SPEC §5.11). */
    val caughtBy: String? = null,
    /** When it was caught. */
    val caughtAt: Long? = null,
    /** "Not spam": the rules never apply to it again (owner, 1 Dec 2026). */
    @ColumnInfo(defaultValue = "0") val notSpam: Boolean = false,
) {
    /** In the Blocked folder. */
    val caught: Boolean get() = caughtBy != null

    /** Archived, for a conversation whose newest message is from [latest]. */
    fun archived(latest: Long): Boolean = archivedAt != null && latest <= archivedAt

    fun muted(now: Long = System.currentTimeMillis()): Boolean = mutedUntil != null && now < mutedUntil

    val empty: Boolean get() = !pinned && archivedAt == null && mutedUntil == null && caughtBy == null && !notSpam

    companion object {
        /** Muted until turned off. */
        const val FOREVER = Long.MAX_VALUE
    }
}

@Dao
interface ConversationFlagsDao {
    @Query("SELECT * FROM conversation_flags WHERE addresses = :addresses")
    suspend fun get(addresses: String): ConversationFlags?

    @Query("SELECT * FROM conversation_flags WHERE addresses = :addresses")
    fun observe(addresses: String): Flow<ConversationFlags?>

    @Query("SELECT * FROM conversation_flags")
    fun observeAll(): Flow<List<ConversationFlags>>

    @Query("SELECT * FROM conversation_flags")
    suspend fun all(): List<ConversationFlags>

    @Upsert
    suspend fun put(flags: ConversationFlags)

    @Query("DELETE FROM conversation_flags WHERE addresses IN (:addresses)")
    suspend fun delete(addresses: List<String>)

    /** Changes [addresses]' flags with [change], from what is kept (or nothing); a row left with nothing set goes. */
    @Transaction
    suspend fun update(addresses: String, change: (ConversationFlags) -> ConversationFlags) {
        val now = change(get(addresses) ?: ConversationFlags(addresses))
        if (now.empty) delete(listOf(addresses)) else put(now)
    }
}

/** The app's own database: what the system's Telephony provider has no place for. Never backed up by the system. Version 2 adds the conversations' SIMs, 3 the drafts' subject and attachments, 4 the conversations' pins, archive and mute, 5 the Blocked folder (the rule that caught a conversation, Not spam), 6 the scheduled messages. */
@Database(entities = [Draft::class, MessageMeta::class, Sending::class, ConversationSim::class, ConversationFlags::class, Scheduled::class], version = 6, autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6)])
abstract class MessagesDatabase : RoomDatabase() {
    abstract fun drafts(): DraftDao

    abstract fun meta(): MessageMetaDao

    abstract fun sending(): SendingDao

    abstract fun sims(): ConversationSimDao

    abstract fun flags(): ConversationFlagsDao

    abstract fun scheduled(): ScheduledDao

    companion object {
        @Volatile private var instance: MessagesDatabase? = null

        fun get(context: Context): MessagesDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder<MessagesDatabase>(context.applicationContext, "messages.db")
                .setDriver(AndroidSQLiteDriver())
                .build()
                .also { instance = it }
        }
    }
}

/** A conversation's key in the app's database: its addresses, each as [Addresses.key] compares them, sorted. */
object Conversations {
    fun key(addresses: Collection<String>): String = addresses.map { Addresses.key(it) }.sorted().joinToString(",")
}
