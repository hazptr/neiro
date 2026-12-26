package neiro.downloads

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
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
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import mihon.icons.materialsymbols.R as MaterialSymbolsR

@ContributesTo(AppScope::class)
interface DownloadLocationGraph {
    val storagePreferences: StoragePreferences
    val storageManager: StorageManager
    val downloadManager: DownloadManager
    val downloadPreferences: DownloadPreferences
    val preferenceStore: PreferenceStore
}

/**
 * Whether the storage location is one the app may write to, and the request to pick one when it isn't. A folder picked
 * in the system picker is one; a file path, which is what an unset location is (Mihon's default folder), only with
 * all-files access (the storage permission before Android 11). Without it the folder may exist and even take new
 * folders, but not their files.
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

    /** Whether the storage location is a folder the app was granted; replaced by tests. */
    internal var granted: () -> Boolean = {
        granted(graph().storagePreferences.baseStorageDirectory.get(), ::allFilesAccess, ::isHeld)
    }

    /** Shows the notification asking for a folder; replaced by tests. */
    internal var notify: () -> Unit = { showNotification(Injekt.get<Application>()) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _asking = MutableStateFlow(false)

    /** A start of downloads waits for a folder to be picked. */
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

    /** Whether [location] (the storage location preference) is a folder the app may write to. */
    internal fun granted(location: String, allFiles: () -> Boolean, isHeld: (String) -> Boolean): Boolean =
        if (location.startsWith("file:", ignoreCase = true)) allFiles() else isHeld(location)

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

    private fun allFilesAccess(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            Injekt.get<Application>(),
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** The downloads folder; null without a storage location the app may write to. */
    fun root(storageManager: StorageManager): UniFile? =
        if (granted()) storageManager.getDownloadsDirectory() else null

    /**
     * Called by Mihon's start of downloads: true, asking for a folder, when there is no storage location to download
     * to. The queue stays as it is, and starts once a folder is picked.
     */
    fun holdsBack(): Boolean {
        if (granted()) return false
        _asking.value = true
        if (shown.get() == 0) notify()
        return true
    }

    /** A screen that shows the prompt came to the front ([front]) or left it. */
    internal fun shown(front: Boolean) {
        if (front) shown.incrementAndGet() else shown.decrementAndGet()
    }

    /** The prompt was opened from the notification. */
    internal fun ask() {
        _asking.value = true
    }

    /** Whether to ask once the app is in front and set up: a restore may end in the background. */
    internal val askLater: Preference<Boolean>
        get() = graph().preferenceStore.getBoolean(Preference.appStateKey("neiro_ask_folder"), false)

    /** Whether chapters download by themselves with the settings there are. */
    internal fun downloadsAlone(preferences: DownloadPreferences): Boolean =
        preferences.downloadNewChapters.get() || preferences.autoDownloadWhileReading.get() > 0

    /** A backup was restored, its settings too: chapters that will download need a folder. */
    fun onRestored() {
        if (!granted() && downloadsAlone(graph().downloadPreferences)) askLater.set(true)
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
     * [preference] (the storage location) as the picker sets it: once the storage has followed a picked folder, the
     * queued downloads start.
     */
    internal fun picking(
        preference: Preference<String>,
    ): Preference<String> = object : Preference<String> by preference {
        override fun set(value: String) {
            val graph = graph()
            val changes = graph.storageManager.changes
            val followed = if (value == preference.get()) null else followed(changes)
            preference.set(value)
            _asking.value = false
            NotificationManagerCompat.from(Injekt.get<Application>()).cancel(NOTIFICATION_ID)
            scope.launch {
                withTimeoutOrNull(10.seconds) { followed?.join() }
                _picks.update { it + 1 }
                graph.downloadManager.startDownloads()
            }
        }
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
            setContentTitle(context.stringResource(MR.strings.no_location_set))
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
