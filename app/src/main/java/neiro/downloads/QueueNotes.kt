package neiro.downloads

import eu.kanade.tachiyomi.data.download.model.Download
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import tachiyomi.core.common.preference.Preference
import kotlin.time.Duration.Companion.seconds

/** A chapter that failed, as a notification says it. */
class FailedNote(
    val chapterId: Long,
    val mangaId: Long,
    val series: String,
    val chapter: String,
    val reason: String?,
)

/** The two notifications of the queue. */
interface QueueNotices {
    /** Shows or updates what the queue waits for, with [left] still to be downloaded. */
    fun show(stop: QueueStatus, left: List<Download>, isQuiet: Boolean)
    fun isShown(): Boolean
    fun cancel()

    fun showFailed(failed: List<FailedNote>)
    fun isFailedShown(): Boolean
    fun cancelFailed()
}

/**
 * When the queue's notifications come and go: one for what it waits for, which returns once it was swiped away only for
 * something else, and one for what failed since the user last saw to that.
 */
class QueueNotes(
    private val system: QueueNotices,
    /** What the queue's notification was last for, also swiped away; empty for none. */
    private val said: Preference<String>,
    /** What the phone has no connection for. */
    private val network: () -> QueueWait?,
    private val networkChanges: () -> Flow<Unit>,
    private val pending: () -> List<Download>,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private var job: Job? = null

    /** How many were left when it was last shown. */
    private var left = 0

    /** What was last shown in this process: the same again makes no sound. */
    private var last = ""

    /** The queue stopped for [stop], or runs: null. */
    @Synchronized
    fun say(stop: QueueStatus?) {
        job?.cancel()
        val key = stop?.key
        val isEmpty = pending().isEmpty()
        if (key == null || isEmpty) {
            // Each start looks for space again: what was swiped away doesn't come back with it
            val isSwiped = said.get() == QueueWait.SPACE.name && !system.isShown()
            if (isEmpty || stop != null || !isSwiped) forget()
            return
        }
        if (key == said.get()) {
            changed()
            if (system.isShown()) job = scope.launch { follow(stop) }
            return
        }
        forget()
        val isLate = stop.isBrief
        job = scope.launch {
            if (isLate) delay(BRIEF)
            val lacking = if (isLate) network() else null
            // Back by now, and the system is about to start the work
            if (lacking == null && stop.isOfConnection) return@launch follow(null)
            val now = lacking?.let(QueueStatus::Waiting) ?: stop
            show(now, currentCoroutineContext().job)
            follow(now)
        }
    }

    /** The queue changed: so does how much is left of it. */
    @Synchronized
    fun changed() {
        val pending = pending()
        if (pending.isEmpty()) {
            job?.cancel()
            return forget()
        }
        val stop = statusOf(said.get()) ?: return
        if (pending.size != left && system.isShown()) {
            left = pending.size
            system.show(stop, pending, isQuiet = true)
        }
    }

    @Synchronized
    private fun show(stop: QueueStatus, by: Job) {
        val key = stop.key
        val pending = pending()
        if (!by.isActive || key == null || pending.isEmpty()) return
        said.set(key)
        left = pending.size
        system.show(stop, pending, isQuiet = last == key)
        last = key
    }

    /** Also one that [said] knows nothing of: Android can end the app before that is written. */
    private fun forget() {
        if (said.get().isEmpty() && !system.isShown()) return
        system.cancel()
        said.set("")
    }

    /** One connection may come where another is needed, for which nothing starts; null for [stop]: it is back. */
    private suspend fun follow(stop: QueueStatus?) {
        if (stop?.isOfConnection == false) return
        val wait = (stop as? QueueStatus.Waiting)?.wait
        networkChanges().collect {
            val now = network()
            if (now != null && now != wait && currentCoroutineContext().isActive) say(QueueStatus.Waiting(now))
        }
    }

    private val failed = LinkedHashMap<Long, FailedNote>()

    private var isSeen = false

    /** They can fail faster than Android takes notifications. */
    private val failures = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (change in failures) {
                showFailed()
                delay(1.seconds)
            }
        }
    }

    fun failed(download: Download, reason: String?) {
        synchronized(this) {
            if (isSeen) return
            val chapter = download.chapter
            failed[chapter.id] = FailedNote(chapter.id, download.manga.id, download.manga.title, chapter.name, reason)
        }
        val _ = failures.trySend(Unit)
    }

    /** A chapter was downloaded: what stopped the queue before is over, and is said if it comes again. */
    @Synchronized
    fun finished() {
        if (said.get() != QueueWait.SPACE.name) return
        forget()
        last = ""
    }

    /** Only [chapterIds] are still failed. */
    fun keep(chapterIds: Set<Long>) {
        val isLess = synchronized(this) {
            val isChanged = failed.keys.retainAll(chapterIds)
            // With none left also one from an earlier process goes
            chapterIds.isEmpty() || (isChanged && (failed.isEmpty() || system.isFailedShown()))
        }
        if (isLess) {
            val _ = failures.trySend(Unit)
        }
    }

    /** A run begins, with a notification of its own if the last one's is gone. */
    @Synchronized
    fun started() {
        if (failed.isNotEmpty() && !system.isFailedShown()) failed.clear()
    }

    /** The queue is in sight, which has what failed. */
    @Synchronized
    fun seen(isSeen: Boolean) {
        this.isSeen = isSeen
        if (isSeen) dropFailed()
    }

    @Synchronized
    fun dropFailed() {
        failed.clear()
        system.cancelFailed()
    }

    @Synchronized
    private fun showFailed() {
        if (failed.isEmpty()) system.cancelFailed() else system.showFailed(failed.values.toList())
    }

    private companion object {
        /** What is over before this isn't said. */
        val BRIEF = 10.seconds

        const val PAUSED = "PAUSED"

        /** What the notification is for; null for what has none. The move has its own. */
        val QueueStatus.key: String?
            get() = when (this) {
                QueueStatus.Paused -> PAUSED
                is QueueStatus.Waiting -> wait.name.takeIf { wait != QueueWait.MOVE && wait != QueueWait.MOVE_STUCK }
                else -> null
            }

        fun statusOf(key: String): QueueStatus? = when (key) {
            PAUSED -> QueueStatus.Paused
            else -> QueueWait.entries.find { it.name == key }?.let(QueueStatus::Waiting)
        }

        val QueueStatus.isOfConnection: Boolean
            get() = this is QueueStatus.Waiting && (wait == QueueWait.NETWORK || wait == QueueWait.WIFI)

        val QueueStatus.isBrief: Boolean
            get() = isOfConnection || (this is QueueStatus.Waiting && wait == QueueWait.SYSTEM)
    }
}
