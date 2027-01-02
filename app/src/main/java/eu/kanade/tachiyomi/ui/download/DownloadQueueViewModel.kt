package eu.kanade.tachiyomi.ui.download

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class DownloadQueueViewModel(
    private val downloadManager: DownloadManager,
    private val locked: neiro.library.LockedDownloads,
) : ViewModel() {

    val state: StateFlow<neiro.downloads.QueuePage> = neiro.downloads.queuePage(downloadManager, locked)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), neiro.downloads.QueuePage())

    fun startDownloads() {
        viewModelScope.launch { downloadManager.resumeDownloads() }
    }

    fun pauseDownloads() {
        viewModelScope.launch { downloadManager.pauseDownloads() }
    }

    fun clearQueue() {
        if (locked.cancelShown(viewModelScope)) return
        viewModelScope.launch { downloadManager.clearQueue() }
    }

    fun retry(downloads: List<Download>) {
        viewModelScope.launch { downloadManager.retryDownloads(downloads.map { it.chapter.id }) }
    }

    fun reorder(downloads: List<Download>) {
        viewModelScope.launch { downloadManager.reorderQueue(locked.inQueue(downloads)) }
    }

    fun cancel(downloads: List<Download>) {
        viewModelScope.launch { downloadManager.cancelQueuedDownloads(downloads) }
    }

    /**
     * Moves [download] to the top or bottom of its section.
     */
    fun move(download: Download, toTop: Boolean) {
        reorder(
            state.value.flatMap { section ->
                if (download in section.downloads) {
                    val others = section.downloads - download
                    if (toTop) listOf(download) + others else others + download
                } else {
                    section.downloads
                }
            },
        )
    }

    /**
     * Moves all the downloads of the manga of [download] to the top or bottom of the queue.
     */
    fun moveSeries(download: Download, toTop: Boolean) {
        val (selectedSeries, otherSeries) = state.value
            .flatMap { it.downloads }
            .partition { it.manga.id == download.manga.id }
        reorder(if (toTop) selectedSeries + otherSeries else otherSeries + selectedSeries)
    }

    fun cancelSeries(download: Download) {
        val allDownloadsForSeries = state.value
            .flatMap { it.downloads }
            .filter { it.manga.id == download.manga.id }
        if (allDownloadsForSeries.isNotEmpty()) {
            cancel(allDownloadsForSeries)
        }
    }

    /**
     * Sorts the downloads of every section by [selector].
     */
    fun <R : Comparable<R>> reorderQueue(selector: (Download) -> R?, reverse: Boolean = false) {
        reorder(
            state.value.flatMap { section ->
                section.downloads.sortedBy(selector).let { if (reverse) it.reversed() else it }
            },
        )
    }
}

/**
 * Downloads of the queue from one source.
 */
@Immutable
data class DownloadQueueSection(
    val id: Long,
    val name: String,
    val downloads: List<Download>,
)
