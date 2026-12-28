package neiro.library

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** The download queue as the queue screens show and change it while views are locked: without the hidden series. */
object LockedDownloads {

    private val downloadManager: DownloadManager by lazy {
        Injekt.get<Application>().metroGraph<LockedDownloadsGraph>().downloadManager
    }

    /** [queue] without the downloads of the series hidden now. */
    fun queue(queue: Flow<List<Download>>): Flow<List<Download>> = HiddenSeries.filter(queue) { it.manga.id }

    /**
     * Cancels the downloads shown, in [scope], when the queue also holds hidden ones, which stay queued; false, doing
     * nothing, when it holds none, so the whole queue can be cleared.
     */
    fun cancelShown(scope: CoroutineScope): Boolean {
        val (hidden, shown) = downloadManager.queueState.value.partition { HiddenSeries.isHidden(it.manga.id) }
        if (hidden.isEmpty()) return false
        if (shown.isNotEmpty()) scope.launch { downloadManager.cancelQueuedDownloads(shown) }
        return true
    }

    /**
     * The whole queue in the order of [shown], the downloads the screen lists as still to come. The hidden and the
     * failed ones keep their place.
     */
    fun inQueue(shown: List<Download>): List<Download> =
        keepHiddenSlots(downloadManager.queueState.value, shown, {
            it.chapter.id
        }) { it.chapter.id in downloadManager.downloadFailures.value || HiddenSeries.isHidden(it.manga.id) }

    /**
     * [queue] reordered to [shown]: each [hidden] item keeps its slot, and the others' slots take [shown]'s items in
     * order, then any item of [queue] that [shown] lacks, in its order. Items of [shown] no longer in [queue] go.
     */
    fun <T, K> keepHiddenSlots(queue: List<T>, shown: List<T>, key: (T) -> K, hidden: (T) -> Boolean): List<T> {
        val visible = queue.filterNot(hidden)
        val visibleKeys = visible.mapTo(HashSet(), key)
        val ordered = shown.filter { key(it) in visibleKeys }.distinctBy(key)
        val orderedKeys = ordered.mapTo(HashSet(), key)
        val fill = (ordered + visible.filterNot { key(it) in orderedKeys }).iterator()
        return queue.map { if (hidden(it)) it else fill.next() }
    }
}

@ContributesTo(AppScope::class)
interface LockedDownloadsGraph {
    val downloadManager: DownloadManager
}
