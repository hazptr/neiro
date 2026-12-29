package neiro.downloads

import androidx.work.ListenableWorker.Result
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
 * @param toForeground shows the worker's notification.
 * @param restart puts new work in place of this one.
 * @param isForWifi whether the system starts this work with Wi-Fi only, or never can.
 */
class QueueWork(
    private val downloader: Downloader,
    private val queue: DownloadQueue,
    private val isStopped: () -> Boolean,
    private val toForeground: suspend () -> Unit,
    private val restart: () -> Unit,
    private val isForWifi: Boolean,
) {
    suspend fun run(): Result {
        queue.awaitRestored()
        if (queue.paused.get()) return Result.success()
        queue.obstacle()?.let { wait ->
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

        var wait: QueueWait? = null
        var isMine = false
        try {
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
            withContext(NonCancellable) { isMine = letGo(wait) }
        }
        if (!isMine) return Result.success()

        if (!queue.hasLeft(downloader.queueState.value) || queue.paused.get()) return Result.success()
        // None said: those left aren't for mobile data, or the downloads are being moved
        val stop = wait ?: queue.held ?: queue.obstacle() ?: QueueWait.SYSTEM
        if (queue.held == null) downloader.hold(stop)
        return when (stop) {
            // New work, as each try of this one would wait longer
            QueueWait.NETWORK, QueueWait.WIFI, QueueWait.SYSTEM -> {
                restart()
                Result.success()
            }
            QueueWait.FOLDER -> Result.retry()
            // The user, or the end of the move, starts it
            else -> Result.success()
        }
    }

    /** Starts the downloader, or takes it from the worker this one replaced; false when there is nothing to do. */
    private suspend fun takeOver(): Boolean = handover.withLock {
        owner = this
        if (!downloader.isRunning) queue.hold(null)
        startOrRunning()
    }

    /** Chapters may have joined while it finished. */
    private suspend fun goesOn(): Boolean = !queue.paused.get() && queue.held == null && startOrRunning()

    private suspend fun startOrRunning() = downloader.start() || downloader.isRunning

    /** Whether it was still this one's downloader. */
    private suspend fun letGo(wait: QueueWait?): Boolean = handover.withLock {
        if (owner !== this) return@withLock false
        owner = null
        if (downloader.isRunning && (wait != null || isStopped())) {
            downloader.hold(wait ?: queue.obstacle() ?: QueueWait.SYSTEM)
        }
        !isStopped()
    }

    private companion object {
        /** Replaced work and the one in its place can run side by side for a moment. */
        val handover = Mutex()

        var owner: QueueWork? = null
    }
}
