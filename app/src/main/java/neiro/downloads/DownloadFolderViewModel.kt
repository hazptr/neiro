package neiro.downloads

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.repeatOnLifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.data.download.DownloadManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.download.service.DownloadPreferences

/** The prompt for a download folder, and what starts the queue again with the app in front ([DownloadFolderHost]). */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class DownloadFolderViewModel(
    private val location: DownloadLocation,
    private val request: FolderRequest,
    private val downloadManager: DownloadManager,
    private val downloadPreferences: DownloadPreferences,
    private val ownDownloads: OwnDownloads,
    private val sights: QueueSights,
) : ViewModel() {

    val asking: StateFlow<Boolean> = request.asking

    val choosing: StateFlow<FolderRequest.Choosing?> = request.choosing

    /** The storage location for a picker ([FolderRequest.picking]). */
    val picked: Preference<String> = request.picking()

    /** Where the picker opens from the prompt. */
    fun start() = request.start()

    fun isGone(): Boolean = location.isGone()

    /** The app came to the front, or left it. */
    fun front(now: Boolean) {
        request.shown(now)
        if (now) ownDownloads.goOn()
    }

    /** From the notification: the folder may be back by now. */
    fun pick() {
        if (location.isGone()) request.ask()
    }

    fun showFailed() {
        sights.failedAsked.value = true
    }

    /** Turns the prompt down; whether downloads wait on for a folder. */
    fun cancel(): Boolean {
        request.cancelled()
        return location.isGone() && downloadManager.queueState.value.isNotEmpty()
    }

    /** There is no picker. */
    fun cantPick() = request.cancelled()

    fun chosen() = request.chosen()

    suspend fun freeQueue() = ownDownloads.freeQueue()

    suspend fun goOnInFront(lifecycle: Lifecycle, isUpdating: Flow<Boolean>) =
        goOnInFront(lifecycle, downloadPreferences.downloadOnlyOverWifi.changes(), isUpdating) {
            downloadManager.goOn()
        }

    /** Ends the prompt once a folder that is gone is back: its card was only out for a while. */
    suspend fun awaitBack(lifecycle: Lifecycle) {
        if (!withContext(Dispatchers.IO) { location.isGone() }) return
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            withContext(Dispatchers.IO) { request.awaitBack() }
        }
    }

    /**
     * Chapters queued while the queue waits for a folder: ask again. Mihon starts an empty queue itself, and what fills
     * one without that is the last session's, already turned down.
     */
    suspend fun askForMore() {
        var queued = downloadManager.queueState.value.size
        downloadManager.queueState.collect { queue ->
            if (queued in 1..<queue.size && !downloadManager.isDownloaderRunning.first() && location.isGone()) {
                request.ask()
            }
            queued = queue.size
        }
    }
}

/**
 * Calls [goOn] each time the app comes to the front, for what was left when it was closed or a folder that is back, and
 * on [changes] of whether downloads are for Wi-Fi only, for a queue that waits for it. Not while the library
 * [is updated][isUpdating], at whose end the queue starts; the system can say so of an update that ended with the app,
 * for a moment after a start.
 */
internal suspend fun goOnInFront(
    lifecycle: Lifecycle,
    changes: Flow<Boolean>,
    isUpdating: Flow<Boolean>,
    goOn: suspend () -> Unit,
) = lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
    changes.collectLatest {
        val _ = isUpdating.first { !it }
        goOn()
    }
}
