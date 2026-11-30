package sh.hnet.messages.data

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.flow.Flow

/**
 * A conversation's unsent text (LOGIKA §3.3, D7): kept here, not as the provider's draft, whose triggers would move the thread to the top with "now" in every messaging app.
 */
@Entity(tableName = "draft")
data class Draft(@PrimaryKey val threadId: Long, val text: String, val updatedAt: Long, val addresses: String = "") {
    /** The conversation's participants, kept with the draft: the provider removes a thread without messages (its draft-only thread too), and they find it again. */
    val recipients: List<String> get() = addresses.split('\n').filter { it.isNotBlank() }

    companion object {
        fun of(threadId: Long, text: String, recipients: List<String>) = Draft(threadId, text, System.currentTimeMillis(), recipients.joinToString("\n"))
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

@Dao
interface DraftDao {
    @Query("SELECT * FROM draft")
    fun observeAll(): Flow<List<Draft>>

    @Query("SELECT * FROM draft WHERE threadId = :threadId")
    suspend fun get(threadId: Long): Draft?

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
}

/** The app's own database: what the system's Telephony provider has no place for. Never backed up by the system. */
@Database(entities = [Draft::class, MessageMeta::class, Sending::class], version = 1)
abstract class MessagesDatabase : RoomDatabase() {
    abstract fun drafts(): DraftDao

    abstract fun meta(): MessageMetaDao

    abstract fun sending(): SendingDao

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
