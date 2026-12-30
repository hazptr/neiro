package neiro.downloads

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.download.DownloadQueueSection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import mihon.core.metro.AppCoroutineScope
import neiro.library.LockedDownloads

/** What failed of one source for one [reason], the source's or the system's own words; null when there were none. */
@Immutable
data class FailedGroup(val source: Long, val reason: String?, val downloads: List<Download>)

/**
 * The download queue as its screen shows it: the sections of what is still to be downloaded, and what [failed].
 * [status] is null until it is known.
 */
@Immutable
data class QueuePage(
    val sections: List<DownloadQueueSection> = emptyList(),
    val failed: List<FailedGroup> = emptyList(),
    val status: QueueStatus? = null,
) : List<DownloadQueueSection> by sections {
    val failedCount: Int = failed.sumOf { it.downloads.size }

    /** Whether there is nothing at all, failed or not. */
    val isBlank: Boolean get() = sections.isEmpty() && failed.isEmpty()

    /** Whether its chapters are on their way, or will be without the user. */
    val goesOn: Boolean get() = status?.needsResume != true

    /** Whether chapters are downloaded now. */
    val isRunning: Boolean get() = status == QueueStatus.Running || status == QueueStatus.MobileData
}

/** Whether the queue only goes on when the user says so. */
val QueueStatus.needsResume: Boolean
    get() = when (this) {
        QueueStatus.Paused -> true
        is QueueStatus.Waiting -> wait == QueueWait.FOLDER || wait == QueueWait.SPACE || wait == QueueWait.SYSTEM
        else -> false
    }

/** This, for the [pending] and [failed] chapters in sight: the whole queue may have others. */
internal fun QueueStatus.seen(pending: Int, failed: Int): QueueStatus = when {
    pending == 0 -> if (failed == 0) QueueStatus.Empty else QueueStatus.Failed

    // The queue is ahead of its status for a moment
    this == QueueStatus.Empty || this == QueueStatus.Failed -> QueueStatus.Running

    else -> this
}

internal fun queuePage(downloads: List<Download>, failures: Map<Long, String?>, status: QueueStatus): QueuePage {
    val (failed, pending) = downloads.partition { it.chapter.id in failures }
    return QueuePage(
        sections = pending.groupBy { it.source.id }
            .map { (id, downloads) -> DownloadQueueSection(id, downloads.first().source.name, downloads) },
        failed = failed.groupBy { it.source.id to failures[it.chapter.id]?.takeIf(String::isNotBlank) }
            .map { (key, downloads) -> FailedGroup(key.first, key.second, downloads) },
        status = status.seen(pending.size, failed.size),
    )
}

/** For Mihon's queue screen, in place of its sections. */
fun queuePage(manager: DownloadManager): Flow<QueuePage> = combine(
    LockedDownloads.queue(manager.queueState),
    manager.downloadFailures,
    manager.queueStatus,
    ::queuePage,
).distinctUntilChanged().flowOn(Dispatchers.Default)

/** What the rest of the app says of the queue. */
@Inject
@SingleIn(AppScope::class)
class QueueSights(
    val manager: DownloadManager,
    val queue: DownloadQueue,
    @AppCoroutineScope val scope: CoroutineScope,
) {
    @Immutable
    data class Now(val status: QueueStatus, val pending: Int, val failed: Int)

    private val shown = LockedDownloads.queue(manager.queueState)

    /** Without the hidden series; null until it is known. */
    val now: StateFlow<Now?> = combine(shown, queue.failures, manager.queueStatus) { downloads, failures, status ->
        val failed = downloads.count { it.chapter.id in failures }
        val pending = downloads.size - failed
        Now(status.seen(pending, failed), pending, failed)
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** Whether chapters wait for the user to make room. */
    val lacksSpace: Flow<Boolean> = combine(
        shown,
        queue.failures,
        queue.isOutOfSpace.changes(),
        queue.paused.changes(),
    ) { downloads, failures, isOutOfSpace, isPaused ->
        isOutOfSpace && !isPaused && downloads.any { it.chapter.id !in failures }
    }.onStart { emit(false) }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** The queue is to open with what failed listed. */
    val failedAsked = MutableStateFlow(false)

    /** Drops that when nothing failed, which isn't known before the queue is restored. */
    suspend fun dropFailedAsked() {
        queue.awaitRestored()
        val failures = queue.failures.value
        if (manager.queueState.value.none { it.chapter.id in failures }) failedAsked.value = false
    }
}

@ContributesTo(AppScope::class)
interface QueueSightsGraph {
    val queueSights: QueueSights
}
