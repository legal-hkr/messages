package sh.hnet.messages.mms

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * The files an MMS's PDU passes through on its way to or from the system's MmsService (`cache/mms/`): served by the app's own FileProvider, not exported – the system grants MmsService the URI for the one request. Removed when done; leftovers older than a day go at start.
 */
object MmsFiles {
    private fun dir(context: Context) = File(context.cacheDir, "mms").apply { mkdirs() }

    fun file(context: Context, name: String): File = File(dir(context), name)

    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)

    /** Files a request left behind (the process ended before its answer). */
    fun tidy(context: Context) {
        val old = System.currentTimeMillis() - DAY_MS
        dir(context).listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
        // Attachments handed to other apps to open (cache/shared/<part>/<name>): not kept past a day after their last copy
        File(context.cacheDir, "shared").listFiles()?.filter { dir -> (dir.listFiles()?.maxOfOrNull { it.lastModified() } ?: dir.lastModified()) < old }?.forEach { it.deleteRecursively() }
    }

    const val AUTHORITY_SUFFIX = ".mms"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
}
