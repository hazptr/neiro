package neiro.setup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toFile
import androidx.core.net.toUri
import dev.zacsweers.metro.Inject
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The file a restore reads. One shared by another app can only be read while this process lives, but Android may end it
 * halfway, and the user may restore again: the app keeps a copy of such a file until the end was seen.
 */
@Inject
class RestoreFiles(private val context: Context) {

    private val folder get() = File(context.noBackupFilesDir, "neiro_restore")

    /** [uri], or a copy of it where it can't be read for good. */
    fun lasting(uri: Uri): Uri {
        if (uri.scheme == "file" && uri.toFile().parentFile == folder) return uri
        val copy = lastingCopy(folder, isLasting(uri)) {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Nothing to read at $uri")
        }
        return copy?.toUri() ?: uri
    }

    /** What [uri] is called where it is, null where that isn't said. */
    fun nameOf(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: Exception) {
        // Whatever the app that has the file throws
        logcat(LogPriority.WARN, e)
        null
    } ?: uri.lastPathSegment

    /** Lets go of [uri] and of the copy. */
    fun clear(uri: Uri?) {
        val _ = folder.deleteRecursively()
        if (uri == null || context.contentResolver.persistedUriPermissions.none { it.uri == uri }) return
        context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun isLasting(uri: Uri): Boolean {
        val isHeld = context.contentResolver.persistedUriPermissions.any {
            it.isReadPermission && (it.uri == uri || it.uri.isTreeOf(uri))
        }
        if (isHeld) return true
        return try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

/** Whether [other] is this folder, as the user picked it, or something in it. */
internal fun Uri.isTreeOf(other: Uri): Boolean = authority == other.authority &&
    DocumentsContract.isTreeUri(this) && DocumentsContract.isTreeUri(other) &&
    DocumentsContract.getTreeDocumentId(this) == DocumentsContract.getTreeDocumentId(other)

/** Null where what [open] reads [isLasting]; else a whole copy of it, the only file in [folder]. */
internal fun lastingCopy(folder: File, isLasting: Boolean, open: () -> InputStream): File? {
    if (isLasting) return null
    val _ = folder.mkdirs()
    val copy = File.createTempFile("backup", ".tachibk", folder)
    try {
        val _ = open().use { input -> copy.outputStream().use { input.copyTo(it) } }
    } catch (e: Exception) {
        val _ = copy.delete()
        throw e
    }
    folder.listFiles()?.forEach { if (it != copy) it.delete() }
    return copy
}
