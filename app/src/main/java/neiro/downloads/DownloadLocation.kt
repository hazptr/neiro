package neiro.downloads

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import neiro.migration.SafStorage
import neiro.storage.hasFolder
import neiro.storage.isMoving
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import java.io.File

/**
 * Where downloads are, and whether that can be used. With no folder picked they are in the app's own storage. A folder
 * that was picked is the only place there is: while it is gone (its card is out, the app's access to it was taken away, it
 * was deleted) nothing is written anywhere else.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadLocation(
    private val context: Context,
    private val preferences: StoragePreferences,
    private val storageManager: StorageManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _picks = MutableStateFlow(0)

    /** Counts the folders picked, the same one again too: the storage and its preference don't change then. */
    val picks: StateFlow<Int> = _picks.asStateFlow()

    /** Whether the app may use the downloads folder there is. */
    fun granted(): Boolean =
        !preferences.hasFolder || preferences.isMoving || isGranted(preferences.baseStorageDirectory.get())

    /** Whether a folder was picked and can't be used now. */
    fun isGone(): Boolean {
        val location = preferences.baseStorageDirectory.get()
        return preferences.hasFolder && !(isGranted(location) && exists(location))
    }

    /** Whether downloads wait to be moved to the folder. */
    fun isMoving(): Boolean = preferences.isMoving

    /** Whether there is a folder the user can put files in. */
    fun hasFolder(): Boolean = preferences.hasFolder && !isGone()

    /** Emits at once and when [isGone] or [isMoving] may have changed by something done in the app. */
    fun changes(): Flow<Any> = merge(picks, preferences.downloadsMove.changes())

    /** The downloads folder; null when the app may not write to it. */
    fun root(): UniFile? = if (granted()) storageManager.getDownloadsDirectory() else null

    /** The free bytes where downloads go; null when that can't be told. Mihon's look can't for a folder picked. */
    fun freeSpace(): Long? = storageManager.getDownloadsDirectory()?.let { folder ->
        DiskUtil.getAvailableStorageSpace(folder).takeIf { it >= 0 }
            ?: SafStorage(context, root = { null }).freeSpace(folder.uri.toString(), ".nomedia")
    }

    /** A folder was picked, or the downloads are where they are to be. */
    internal fun picked() = _picks.update { it + 1 }

    /** Goes back to the app's own storage; ends once the storage has. */
    internal fun forgetFolder(): Job {
        val followed = followed()
        preferences.baseStorageDirectory.delete()
        return followed
    }

    /** Completes on the next change of the storage, the one after now. */
    internal fun followed(): Job {
        val changes = storageManager.changes
        return scope.launch(start = CoroutineStart.UNDISPATCHED) { changes.drop(changes.replayCache.size).first() }
    }

    private fun isGranted(location: String) = granted(location, { File(Uri.parse(it).path!!).canWrite() }, ::isHeld)

    /** The folder [location] as the user reads it. */
    internal fun path(location: String): String =
        UniFile.fromUri(context, Uri.parse(location))?.displayablePath ?: location

    private fun exists(location: String) = UniFile.fromUri(context, Uri.parse(location))?.exists() == true

    /** Whether the user's grant of the folder [location] is still there; also while its card is out. */
    private fun isHeld(location: String): Boolean {
        val uri = Uri.parse(location)
        if (!DocumentsContract.isTreeUri(uri)) return true
        val folder = DocumentsContract.getTreeDocumentId(uri)
        return context.contentResolver.persistedUriPermissions.any {
            it.isWritePermission && it.uri.authority == uri.authority && DocumentsContract.isTreeUri(it.uri) &&
                DocumentsContract.getTreeDocumentId(it.uri) == folder
        }
    }

    companion object {
        /** Whether the app may write to the folder [location]. */
        internal fun granted(location: String, canWrite: (String) -> Boolean, isHeld: (String) -> Boolean): Boolean =
            if (location.startsWith("file:", ignoreCase = true)) canWrite(location) else isHeld(location)
    }
}
