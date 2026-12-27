package neiro.downloads

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import neiro.migration.DownloadFiles
import neiro.migration.SafStorage
import neiro.oldmusic.SafMusicFiles
import neiro.storage.DownloadsMove
import neiro.storage.hasFolder
import neiro.storage.ownDownloads
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StoragePreferences
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** How the move of the downloads to the folder picked is doing. */
sealed interface MoveState {
    data class Running(val share: Float) : MoveState

    /** Not to be done now, for want of [space] when that is known. */
    data class Stuck(val space: Long?) : MoveState
}

/**
 * The downloads made with no folder picked, in the app's own storage, and their move to the first one that is
 * ([MoveToFolder]). Until they are there the app goes on with its own, and nothing is downloaded.
 */
@Inject
@SingleIn(AppScope::class)
class OwnDownloads(
    private val context: Context,
    private val preferences: StoragePreferences,
    private val files: DownloadFiles,
    private val downloadManager: DownloadManager,
    private val downloadCache: DownloadCache,
    preferenceStore: PreferenceStore,
) {
    private val working = Mutex()

    private val _state = MutableStateFlow<MoveState?>(null)
    val state: StateFlow<MoveState?> = _state.asStateFlow()

    /** Up to 0.21.3.46 the queue of an app without a folder waited for one. */
    private val queueFreed = preferenceStore.getBoolean(Preference.appStateKey("neiro_queue_freed"), false)

    private val move get() = preferences.downloadsMove

    /** Replaced by tests. */
    internal var storage: RawStorage = SafStorage(context, root = { null })

    private val mover by lazy {
        MoveToFolder(
            raw = storage,
            record = MoveRecord(File(context.noBackupFilesDir, "neiro_downloads_move")),
            folder = { ref, block ->
                files.withFolders(listOf(ref)) {
                    files.place(ref)?.let { files.recover(it) }
                    block()
                }
            },
            folders = { keys, block -> files.locks.withFolders(keys, block) },
            // Mihon puts that file there when a folder is picked
            freeSpace = { SafMusicFiles(context).freeSpace(it, ".nomedia") },
            onShare = { _state.value = MoveState.Running(it) },
        )
    }

    /** Moves what there is to move, going on where it was left. */
    fun start() {
        if (move.get() != DownloadsMove.NONE) OwnDownloadsWorker.start(context.workManager)
    }

    /** As [start] with the app opened again, unless the user has to do something first. */
    fun goOn() {
        if (_state.value == null) start()
    }

    /** Once, starts a queue that waited for a folder which isn't needed any more. */
    suspend fun freeQueue() {
        if (queueFreed.get()) return
        if (!preferences.hasFolder) {
            // It is read soon after the app starts
            val _ = withTimeoutOrNull(10.seconds) { downloadManager.queueState.first { it.isNotEmpty() } }
            if (downloadManager.queueState.value.isNotEmpty()) downloadManager.startDownloads()
        }
        queueFreed.set(true)
    }

    /** Leaves the downloads in the app and forgets the folder, unless they are all in it. */
    fun cancel() {
        synchronized(this) {
            if (move.get() != DownloadsMove.COPYING) return
            move.set(DownloadsMove.BACK)
        }
        _state.value = null
        start()
    }

    /** For [OwnDownloadsWorker]. */
    internal suspend fun run() = working.withLock {
        try {
            if (move.get() == DownloadsMove.COPYING) copy()
            if (move.get() == DownloadsMove.BACK) takeBack()
            // The pages of an open chapter are still read from there
            if (move.get() == DownloadsMove.CLEARING && readers.get() == 0) clear()
            _state.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Moving the downloads to the folder picked stopped" }
            // A folder that is gone is said by itself, and what is only left to delete is by nobody
            val isStuck = move.get() == DownloadsMove.COPYING && !DownloadLocation.isGone()
            _state.value = if (isStuck) MoveState.Stuck((e as? NotMovedException)?.space) else null
        }
    }

    private suspend fun copy() {
        // Stopped between the two when a folder was picked
        if (!preferences.hasFolder) return move.set(DownloadsMove.BACK)
        _state.value = MoveState.Running(0f)
        files.awaitSweep()
        val own = own() ?: throw NotMovedException()
        val location = preferences.baseStorageDirectory.get()
        val target = target() ?: throw NotMovedException()
        pauseDownloads()
        mover.copy(own, target)
        pauseDownloads()
        mover.finish(own, target) {
            synchronized(this) {
                val isWanted = move.get() == DownloadsMove.COPYING && preferences.baseStorageDirectory.get() == location
                if (isWanted) move.set(DownloadsMove.CLEARING)
            }
            downloadCache.invalidateCache()
        }
        if (move.get() == DownloadsMove.CLEARING) DownloadLocation.settled()
    }

    private suspend fun takeBack() {
        if (preferences.hasFolder) {
            target()?.let { mover.undo(it) }
            // A folder was picked meanwhile
            if (move.get() != DownloadsMove.BACK) return
            DownloadLocation.forgetFolder()
        }
        move.set(DownloadsMove.NONE)
        downloadCache.invalidateCache()
        DownloadLocation.settled()
    }

    private suspend fun clear() {
        mover.clear(own() ?: return, target() ?: return)
        move.set(DownloadsMove.NONE)
    }

    private fun own(): String? = preferences.ownDownloads(context)?.uri?.toString()

    private fun target(): String? = UniFile.fromUri(context, preferences.baseStorageDirectory.get().toUri())
        ?.takeIf { it.exists() }
        ?.createDirectory("downloads")?.uri?.toString()

    private suspend fun pauseDownloads() {
        if (downloadManager.isDownloaderRunning.first()) downloadManager.pauseDownloads()
    }

    companion object {
        private val readers = AtomicInteger()

        /** From `HomeReader.attach`, for every reader. */
        fun readerOpened(activity: ComponentActivity) {
            readers.incrementAndGet()
            activity.lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onDestroy(owner: LifecycleOwner) {
                        val isLast = readers.decrementAndGet() == 0
                        if (isLast && !activity.isChangingConfigurations) DownloadLocation.graph().ownDownloads.goOn()
                    }
                },
            )
        }
    }
}
