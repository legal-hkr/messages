package sh.hnet.messages.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import sh.hnet.messages.MessagesApplication

/** The debug build only: puts the pretend MMSC back at every process's start once a test used it ([PretendMmsc.restore]), so the job's try again in a new process still downloads from it. A provider for its early start; it serves nothing. */
class PretendMmscStart : ContentProvider() {
    override fun onCreate(): Boolean {
        val app = context?.applicationContext as? MessagesApplication ?: return true
        PretendMmsc.restore(app, app.mms, app.mmsSender)
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
