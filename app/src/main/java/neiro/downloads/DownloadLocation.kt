package neiro.downloads

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.app.NotificationManagerCompat
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.notify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.metro.metroGraph
import neiro.storage.DownloadsMove
import neiro.storage.hasFolder
import neiro.storage.isMoving
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import mihon.icons.materialsymbols.R as MaterialSymbolsR

@ContributesTo(AppScope::class)
interface DownloadLocationGraph {
    val storagePreferences: StoragePreferences
    val storageManager: StorageManager
    val downloadManager: DownloadManager
    val downloadCache: DownloadCache
    val ownDownloads: OwnDownloads
}

/**
 * Whether downloads have a place, and the request to pick a folder. With none picked they are in the app's own storage
 * ([OwnDownloads]). A folder that was picked is the only place there is: while it is gone (its card is out, the app's
 * access to it was taken away, it was deleted) nothing is written anywhere else, and the app says so.
 */
object DownloadLocation {

    /** Extra of the notification's intent: open the picker. */
    internal const val EXTRA_PICK = "neiro.pick_download_folder"

    private const val NOTIFICATION_ID = -211

    private val appGraph: DownloadLocationGraph by lazy {
        Injekt.get<Application>().metroGraph<DownloadLocationGraph>()
    }

    /** Replaced by tests. */
    internal var graph: () -> DownloadLocationGraph = { appGraph }

    /** Whether the app may use the downloads folder there is; replaced by tests. */
    internal var granted: () -> Boolean = {
        val preferences = graph().storagePreferences
        !preferences.hasFolder || preferences.isMoving || isGranted(preferences.baseStorageDirectory.get())
    }

    /** Whether a folder was picked and can't be used now; replaced by tests. */
    internal var isGone: () -> Boolean = {
        val preferences = graph().storagePreferences
        val location = preferences.baseStorageDirectory.get()
        preferences.hasFolder && !(isGranted(location) && exists(location))
    }

    /** Whether downloads wait to be moved to the folder; replaced by tests. */
    internal var isMoving: () -> Boolean = { graph().storagePreferences.isMoving }

    /** Whether there is a folder the user can put files in. */
    fun hasFolder(): Boolean = graph().storagePreferences.hasFolder && !isGone()

    /** Shows the notification asking for a folder; replaced by tests. */
    internal var notify: () -> Unit = { showNotification(Injekt.get<Application>()) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _asking = MutableStateFlow(false)

    /** A folder is to be picked: downloads wait for it, or a screen that needs one was opened. */
    val asking: StateFlow<Boolean> = _asking.asStateFlow()

    private val _choosing = MutableStateFlow<Choosing?>(null)

    /** The picker is to open, without the prompt. */
    val choosing: StateFlow<Choosing?> = _choosing.asStateFlow()

    class Choosing(val start: Uri?)

    private val _picks = MutableStateFlow(0)

    /** Counts the folders picked, the same one again too: the storage and its preference don't change then. */
    val picks: StateFlow<Int> = _picks.asStateFlow()

    /** Screens in front that can show the prompt. */
    private val shown = AtomicInteger()

    private fun isGranted(location: String) = granted(location, { File(Uri.parse(it).path!!).canWrite() }, ::isHeld)

    private fun exists(location: String) =
        UniFile.fromUri(Injekt.get<Application>(), Uri.parse(location))?.exists() == true

    /** Whether the app may write to the folder [location]. */
    internal fun granted(location: String, canWrite: (String) -> Boolean, isHeld: (String) -> Boolean): Boolean =
        if (location.startsWith("file:", ignoreCase = true)) canWrite(location) else isHeld(location)

    /** Whether the user's grant of the folder [location] is still there; also while its card is out. */
    private fun isHeld(location: String): Boolean {
        val uri = Uri.parse(location)
        if (!DocumentsContract.isTreeUri(uri)) return true
        val folder = DocumentsContract.getTreeDocumentId(uri)
        return Injekt.get<Application>().contentResolver.persistedUriPermissions.any {
            it.isWritePermission && it.uri.authority == uri.authority && DocumentsContract.isTreeUri(it.uri) &&
                DocumentsContract.getTreeDocumentId(it.uri) == folder
        }
    }

    /** The downloads folder; null when the app may not write to it. */
    fun root(storageManager: StorageManager): UniFile? =
        if (granted()) storageManager.getDownloadsDirectory() else null

    /**
     * Called by Mihon's start of downloads: true while the folder picked is gone, asking for one, or what was downloaded
     * before is still on its way there. The queue stays as it is, and starts after that.
     */
    fun holdsBack(): Boolean {
        if (!isGone()) return isMoving()
        _asking.value = true
        if (shown.get() == 0) notify()
        return true
    }

    /** A screen that shows the prompt came to the front ([front]) or left it. */
    internal fun shown(front: Boolean) {
        if (front) shown.incrementAndGet() else shown.decrementAndGet()
    }

    /** The prompt was opened from the notification, or by a screen that needs a folder. */
    internal fun ask() {
        _asking.value = true
    }

    /** Opens the picker, at the folder [start] when there is one. */
    internal fun choose(start: Uri?) {
        _choosing.value = Choosing(start)
    }

    internal fun chosen() {
        _choosing.value = null
    }

    /** The prompt was turned down: the queue stays, paused. */
    internal fun cancelled() {
        _asking.value = false
    }

    /**
     * [preference] (the storage location) as the picker sets it: once the storage has followed a picked folder, what was
     * downloaded without one moves there, then the queued downloads start.
     */
    internal fun picking(
        preference: Preference<String>,
    ): Preference<String> = object : Preference<String> by preference {
        override fun set(value: String) {
            val graph = graph()
            val isSame = value == preference.get()
            val followed = if (isSame) null else followed(graph.storageManager.changes)
            // First: downloads made up to now are looked for where they are
            val move = graph.storagePreferences.downloadsMove
            if (!preference.isSet() || move.get() == DownloadsMove.BACK) move.set(DownloadsMove.COPYING)
            preference.set(value)
            _asking.value = false
            NotificationManagerCompat.from(Injekt.get<Application>()).cancel(NOTIFICATION_ID)
            scope.launch {
                withTimeoutOrNull(10.seconds) { followed?.join() }
                // It may have been gone when it was last read
                if (isSame) graph.downloadCache.invalidateCache()
                _picks.update { it + 1 }
                if (graph.storagePreferences.isMoving) {
                    graph.ownDownloads.start()
                } else {
                    graph.downloadManager.startDownloads()
                }
            }
        }
    }

    /** The downloads are where they are to be, after a move or with one called off. */
    internal fun settled() {
        _picks.update { it + 1 }
        graph().downloadManager.startDownloads()
    }

    /** Goes back to the app's own storage, returning once the storage has. */
    internal suspend fun forgetFolder() {
        val followed = followed(graph().storageManager.changes)
        graph().storagePreferences.baseStorageDirectory.delete()
        withTimeoutOrNull(10.seconds) { followed.join() }
    }

    /** Completes on the next change of the storage, the one after now. */
    private fun followed(changes: SharedFlow<Unit>) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        changes.drop(changes.replayCache.size).first()
    }

    private fun showNotification(context: Context) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            action = Constants.SHORTCUT_DOWNLOADS
            putExtra(EXTRA_PICK, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.notify(NOTIFICATION_ID, Notifications.CHANNEL_DOWNLOADER_ERROR) {
            setSmallIcon(MaterialSymbolsR.drawable.rounded_filled_warning)
            setContentTitle(context.stringResource(MR.strings.neiro_old_music_lost))
            setContentIntent(pending)
            setAutoCancel(true)
            addAction(
                MaterialSymbolsR.drawable.rounded_filled_warning,
                context.stringResource(MR.strings.onboarding_storage_action_select),
                pending,
            )
        }
    }
}
