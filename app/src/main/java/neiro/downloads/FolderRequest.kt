package neiro.downloads

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.i18n.MR
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** Where the folder picker opens; null for wherever it likes. */
fun interface StartFolder {
    operator fun invoke(): Uri?
}

/**
 * The request to pick a folder for downloads, and what goes on once there is one ([DownloadLocation]).
 *
 * The queue is made with this, and the other two with the queue: they are asked for in functions only.
 */
@Inject
@SingleIn(AppScope::class)
class FolderRequest(
    private val context: Context,
    private val location: DownloadLocation,
    private val preferences: StoragePreferences,
    private val downloadCache: DownloadCache,
    private val startFolder: StartFolder,
    private val downloadManager: Lazy<DownloadManager>,
    private val downloadQueue: Lazy<DownloadQueue>,
    private val ownDownloads: Lazy<OwnDownloads>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _asking = MutableStateFlow(false)

    /** A folder is to be picked: downloads wait for it, or a screen that needs one was opened. */
    val asking: StateFlow<Boolean> = _asking.asStateFlow()

    private val _choosing = MutableStateFlow<Choosing?>(null)

    /** The picker is to open, without the prompt. */
    val choosing: StateFlow<Choosing?> = _choosing.asStateFlow()

    class Choosing(val start: Uri?)

    /** Screens in front that can show the prompt. */
    private val shown = AtomicInteger()

    /** Says that a folder can't be picked; replaced by tests. */
    internal var refuse: (String) -> Unit = {
        context.toast(context.stringResource(MR.strings.invalid_location, location.path(it)))
    }

    /**
     * Called by Mihon's start of downloads: true while the folder picked is gone, asking for one, or what was downloaded
     * before is still on its way there. The queue stays as it is, and starts after that.
     */
    fun holdsBack(): Boolean {
        if (!location.isGone()) return location.isMoving()
        _asking.value = true
        if (shown.get() == 0) downloadQueue.value.say(QueueWait.FOLDER)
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

    /** Ends the request for a folder that is gone once it is back, with which the queue goes on. */
    internal suspend fun awaitBack() {
        while (location.isGone()) delay(2.seconds)
        downloadManager.value.goOn()
        cancelled()
    }

    /** Where the picker is to open. */
    internal fun start(): Uri? = startFolder()

    /** Opens the picker. */
    internal fun choose() {
        _choosing.value = Choosing(start())
    }

    internal fun chosen() {
        _choosing.value = null
    }

    /** The prompt was turned down: the queue stays, paused. */
    internal fun cancelled() {
        _asking.value = false
    }

    /**
     * The storage location as the picker sets it: once the storage has followed a picked folder, what was downloaded
     * without one moves there ([OwnDownloads.pick]), then the queued downloads start.
     */
    internal fun picking(): Preference<String> = object : Preference<String> by preferences.baseStorageDirectory {
        override fun set(value: String) {
            if (isOwn(value, defaultValue())) return refuse(value)
            val isSame = value == get()
            val followed = if (isSame) null else location.followed()
            ownDownloads.value.pick(value)
            _asking.value = false
            downloadQueue.value.say(null)
            scope.launch {
                withTimeoutOrNull(10.seconds) { followed?.join() }
                // It may have been gone when it was last read
                if (isSame) downloadCache.invalidateCache()
                location.picked()
                if (location.isMoving()) {
                    ownDownloads.value.start()
                } else {
                    downloadManager.value.startDownloads()
                }
            }
        }
    }

    /**
     * Whether the folder [location] is the app's own storage [own], or in it: downloads can't move there, they would be
     * deleted as those left behind. Up to Android 10 the picker offers it.
     */
    private fun isOwn(location: String, own: String): Boolean {
        val uri = Uri.parse(location)
        if (uri.authority != EXTERNAL_STORAGE || !DocumentsContract.isTreeUri(uri)) return false
        val folder = "primary:Android/data/${own.substringAfter("/Android/data/")}/"
        return "${DocumentsContract.getTreeDocumentId(uri)}/".startsWith(folder, ignoreCase = true)
    }

    private companion object {
        const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"
    }
}
