package sh.hnet.messages.sms

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A flash (class 0) message waiting to be shown (SPEC §5.3.9, LOGIKA §7): never in the provider until the user saves it.
 *
 * @param date When it came; [sent] when the network says it went
 */
@Serializable
data class Flash(
    val address: String,
    val body: String,
    val subId: Int,
    val date: Long,
    val sent: Long,
    val protocol: Int = 0,
    val replyPath: Boolean = false,
    val serviceCenter: String? = null,
)

/**
 * Flash messages waiting for the user, one at a time, oldest first: a file each in the app's own storage (`files/flash/`), so one isn't lost when the process ends before it is shown. Blocking: off the main thread.
 */
object FlashMessages {
    private val json = Json { ignoreUnknownKeys = true }

    private fun dir(context: Context) = File(context.filesDir, "flash").apply { mkdirs() }

    /** Keeps [flash]; returns its id. */
    @Synchronized
    fun add(context: Context, flash: Flash): String {
        var id = flash.date.toString()
        // Two in the same millisecond: the second one's name moves on
        while (File(dir(context), "$id.json").exists()) id = "${id}_"
        // Whole or not at all: a half-written file (the process ending meanwhile) would be dropped as unreadable, and the network has acknowledged the message
        val file = AtomicFile(File(dir(context), "$id.json"))
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(Flash.serializer(), flash).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
        return id
    }

    /** The oldest waiting, with its id; null when none waits. An unreadable file is dropped. */
    @Synchronized
    fun next(context: Context): Pair<String, Flash>? = all(context).firstOrNull()

    /** Every one waiting, oldest first, with its id. */
    @Synchronized
    fun all(context: Context): List<Pair<String, Flash>> {
        val files = dir(context).listFiles { file -> file.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
        val result = ArrayList<Pair<String, Flash>>()
        for (file in files) {
            try {
                result += file.name.removeSuffix(".json") to json.decodeFromString(Flash.serializer(), AtomicFile(file).readFully().decodeToString())
            } catch (e: Exception) {
                Log.w(TAG, "Dropped an unreadable flash message: ${e.javaClass.simpleName}")
                file.delete()
            }
        }
        return result
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        AtomicFile(File(dir(context), "$id.json")).delete()
    }

    private const val TAG = "FlashMessages"
}
