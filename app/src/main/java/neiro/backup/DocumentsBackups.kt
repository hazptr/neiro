package neiro.backup

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore.MediaColumns
import androidx.core.content.contentValuesOf
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.IOException
import kotlin.time.Clock

/** The files of a folder the app made, by [F]. */
internal interface BackupShelf<F> {
    /** A new file nobody else sees yet. */
    fun create(name: String): F

    /** [file] is whole. */
    fun publish(file: F)

    fun delete(file: F)

    /** The whole ones by name. */
    fun list(): List<Pair<String, F>>
}

/**
 * Automatic backups while no folder is picked: in the device's Documents, where they stay when the app is uninstalled,
 * which its own storage doesn't. No permission is needed for the files an app makes there.
 */
object DocumentsBackups {

    /** Stands for the folder where Mihon passes a folder's uri. */
    val folder: Uri by lazy { android.provider.MediaStore.Files.getContentUri("external_primary") }

    /** As many as Mihon keeps in a folder. */
    private const val KEPT = 4

    /** Makes an automatic backup with [write] when it goes to [folder]; null, doing nothing, for another [uri]. */
    suspend fun save(context: Context, uri: Uri, write: suspend (Uri) -> String): String? {
        if (uri != folder) return null
        val name = BackupCreator.getFilename(context.appGraph.timeZoneContext.currentTimeZone())
        val made = save(DocumentsShelf(context), name, context.packageName) { write(it) }
        context.appGraph.backupPreferences.lastAutoBackupTimestamp.set(Clock.System.now().toEpochMilliseconds())
        return made
    }

    /** Older ones go only once the new one is whole. */
    internal suspend fun <F> save(
        shelf: BackupShelf<F>,
        name: String,
        app: String,
        write: suspend (F) -> String,
    ): String {
        val file = shelf.create(name)
        val made = try {
            write(file).also { shelf.publish(file) }
        } catch (e: Throwable) {
            shelf.delete(file)
            throw e
        }
        val ours = Regex("""${Regex.escape(app)}_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}( \(\d+\))?\.tachibk""")
        shelf.list().filter { ours.matches(it.first) }.sortedByDescending { it.first }.drop(KEPT)
            .forEach { shelf.delete(it.second) }
        return made
    }
}

/** Documents/Neiro. The app sees only what it made since it was installed. */
private class DocumentsShelf(private val context: Context) : BackupShelf<Uri> {

    private val resolver get() = context.contentResolver

    private val path = "${Environment.DIRECTORY_DOCUMENTS}/${context.stringResource(MR.strings.app_name)}/"

    override fun create(name: String): Uri {
        val values = contentValuesOf(
            MediaColumns.RELATIVE_PATH to path,
            MediaColumns.DISPLAY_NAME to name,
            MediaColumns.MIME_TYPE to "application/octet-stream",
            MediaColumns.IS_PENDING to 1,
        )
        val file = resolver.insert(DocumentsBackups.folder, values)
        try {
            // Only a row so far: Mihon writes into a file that is there
            val stream = file?.let { resolver.openOutputStream(it, "w") }
                ?: throw IOException(context.stringResource(MR.strings.create_backup_file_error))
            stream.close()
        } catch (e: Exception) {
            file?.let(::delete)
            throw e
        }
        return file
    }

    override fun publish(file: Uri) {
        val _ = resolver.update(file, contentValuesOf(MediaColumns.IS_PENDING to 0), null, null)
    }

    override fun delete(file: Uri) {
        val _ = resolver.delete(file, null, null)
    }

    override fun list(): List<Pair<String, Uri>> = resolver.query(
        DocumentsBackups.folder,
        arrayOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME),
        "${MediaColumns.RELATIVE_PATH} = ?",
        arrayOf(path),
        null,
    )?.use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(cursor.getString(1) to ContentUris.withAppendedId(DocumentsBackups.folder, cursor.getLong(0)))
            }
        }
    }.orEmpty()
}
