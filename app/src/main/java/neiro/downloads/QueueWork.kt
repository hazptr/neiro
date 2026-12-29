package neiro.downloads

import androidx.work.ListenableWorker.Result
import androidx.work.WorkInfo
import eu.kanade.tachiyomi.data.download.Downloader
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

/**
 * One run of the download worker: starts the downloader, stops it when it has to wait, and sees to it that the work
 * starts again. Nothing runs meanwhile, the wait is the system's.
 *
 * @param isStopped whether the system ended the worker, or another one replaced it.
 * @param whyStopped what ended it then.
 * @param toForeground shows the worker's notification.
 * @param restart puts new work in place of this one.
 * @param isForWifi whether the system starts this work with Wi-Fi only, or never can.
 */
class QueueWork(
    private val downloader: Downloader,
    private val queue: DownloadQueue,
    private val isStopped: () -> Boolean,
    private val whyStopped: suspend () -> End,
    private val toForeground: suspend () -> Unit,
    private val restart: () -> Unit,
    private val isForWifi: Boolean,
) {
    enum class End {
        /** Another worker is in its place, or the work was cancelled. */
        REPLACED,

        /** The connection it needs was lost. */
        CONNECTION,

        /** Android has something else against it. */
        ANDROID,
    }

    suspend fun run(): Result {
        queue.awaitRestored()
        if (queue.paused.get()) return Result.success()
        var wait: QueueWait? = null
        var result = Result.success()
        try {
            obstacle()?.let { return waitFor(it) }
            if (takeOver()) {
                toForeground()
                do {
                    while (wait == null && downloader.isRunning) {
                        delay(1.seconds)
                        wait = queue.network()
                        // The other chapters' turn
                        if (wait == null && queue.endOnWifi()) downloader.updateQueue { it }
                    }
                } while (wait == null && goesOn())
            }
        } finally {
            // The system often ends the work just as this sees the same lost connection
            withContext(NonCancellable) { result = end(wait) }
        }
        return result
    }

    /** For a moment the system also starts work with a connection that was just lost, and then ends it. */
    private suspend fun obstacle(): QueueWait? {
        val first = queue.obstacle()
        if (first != QueueWait.NETWORK && (first != QueueWait.WIFI || !isForWifi)) return first
        repeat(10) {
            delay(queue.settleTime / 10)
            val now = queue.obstacle()
            if (now != first) return now
        }
        return first
    }

    private suspend fun waitFor(wait: QueueWait): Result {
        // Said when the downloads stopped for it, not at each look whether the folder is back
        if (wait != QueueWait.FOLDER) downloader.hold(wait)
        return when {
            wait == QueueWait.MOVE || wait == QueueWait.MOVE_STUCK -> Result.success()
            // Made when mobile data would do: tried again it would look for Wi-Fi now and then, not wait for it
            wait == QueueWait.WIFI && !isForWifi -> {
                restart()
                Result.success()
            }
            else -> Result.retry()
        }
    }

    /** What is left goes on in new work, as each try of this one would wait longer, also with the connection back. */
    private suspend fun end(wait: QueueWait?): Result {
        val end = if (isStopped()) whyStopped() else null
        if (!letGo(wait, end) && end != End.CONNECTION) return Result.success()
        if (end == End.REPLACED || !queue.hasLeft(downloader.queueState.value) || queue.paused.get()) {
            return Result.success()
        }
        // None said: those left aren't for mobile data, or the downloads are being moved
        val stop = wait ?: queue.held ?: queue.obstacle() ?: if (end == End.CONNECTION) lost() else QueueWait.SYSTEM
        if (queue.held == null) downloader.hold(stop)
        return when (stop) {
            QueueWait.NETWORK, QueueWait.WIFI, QueueWait.SYSTEM -> {
                if (end != End.ANDROID) restart()
                Result.success()
            }
            QueueWait.FOLDER -> Result.retry()
            // The user, or the end of the move, starts it
            else -> Result.success()
        }
    }

    /** Starts the downloader, or takes it from the worker this one replaced; false when there is nothing to do. */
    private suspend fun takeOver(): Boolean = handover.withLock {
        // Replaced while it looked: it would take the downloader from its successor and stop it
        if (isStopped()) return@withLock false
        owner = this
        if (!downloader.isRunning) queue.hold(null)
        startOrRunning()
    }

    /** Chapters may have joined while it finished. */
    private suspend fun goesOn(): Boolean = !queue.paused.get() && queue.held == null && startOrRunning()

    private suspend fun startOrRunning() = downloader.start() || downloader.isRunning

    /** Stops the downloader when it still runs with nothing to look after it; false when it is another one's by now. */
    private suspend fun letGo(wait: QueueWait?, end: End?): Boolean = handover.withLock {
        if (owner !== this) return@withLock false
        owner = null
        if (downloader.isRunning && (wait != null || end != null)) {
            downloader.hold(wait ?: queue.obstacle() ?: if (end == End.ANDROID) QueueWait.SYSTEM else lost())
        }
        true
    }

    /** The system ends the work with its connection, and still gives the old state then. */
    private fun lost() = if (queue.needsWifi) QueueWait.WIFI else QueueWait.NETWORK

    companion object {
        /** What ended work for [reason], one of [WorkInfo]'s; [isCurrent]: no other is in its place. */
        suspend fun endOf(reason: Int, isCurrent: suspend () -> Boolean): End = when (reason) {
            WorkInfo.STOP_REASON_NOT_STOPPED,
            // Up to Android 11 it isn't told
            WorkInfo.STOP_REASON_UNKNOWN,
            WorkInfo.STOP_REASON_CANCELLED_BY_APP,
            WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY,
            -> if (isCurrent()) End.CONNECTION else End.REPLACED
            else -> End.ANDROID
        }

        /** Replaced work and the one in its place can run side by side for a moment. */
        private val handover = Mutex()

        private var owner: QueueWork? = null
    }
}
