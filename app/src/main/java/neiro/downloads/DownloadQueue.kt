package neiro.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.Constraints
import androidx.work.NetworkType
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.system.NetworkState
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.connectivityManager
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import neiro.library.LibraryUpdateProgress
import neiro.oldmusic.SafMusicFiles
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.StreamResetException
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.i18n.MR
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What the download queue does. */
sealed interface QueueStatus {
    data object Empty : QueueStatus

    /** Only chapters that failed are left, for the reasons in [DownloadQueue.failures]. Also while it's paused. */
    data object Failed : QueueStatus

    /** By the user, until the user resumes. */
    data object Paused : QueueStatus

    /** Queued by a library update under way, which starts them when it ends. */
    data object Queued : QueueStatus

    data class Waiting(val wait: QueueWait) : QueueStatus

    /** Running with [DownloadQueue.mobileData], though downloads are for Wi-Fi only. */
    data object MobileData : QueueStatus

    data object Running : QueueStatus

    /** Said wherever the queue isn't simply running. */
    val text: StringResource?
        get() = when (this) {
            Paused -> MR.strings.download_notifier_download_paused
            Queued -> MR.strings.neiro_queue_queued
            is Waiting -> wait.text
            MobileData -> MR.strings.neiro_queue_mobile_data
            Empty, Failed, Running -> null
        }
}

/** What a queue waits for, the first that is so; [text] says it. */
enum class QueueWait(val text: StringResource) {
    /** The folder picked, which is gone ([DownloadLocation]); goes on once it's back or another is picked. */
    FOLDER(MR.strings.neiro_old_music_lost),

    /** Goes on when the user resumes, or when downloads are started for something else. */
    SPACE(MR.strings.neiro_old_music_space),

    /** The downloads being moved to the folder picked ([OwnDownloads.state]). */
    MOVE(MR.strings.neiro_migration_moving),

    /** That move, which needs the user. */
    MOVE_STUCK(MR.strings.neiro_storage_not_moved),
    NETWORK(MR.strings.neiro_updates_wait_network),
    WIFI(MR.strings.neiro_updates_wait_wifi),

    /** Android stopped the work or doesn't start it. */
    SYSTEM(MR.strings.neiro_updates_stop_time),
}

/** A download that can't go on because of what the whole queue has to wait for. */
class QueueWaitException(val wait: QueueWait) : Exception()

/**
 * Why Mihon's download queue isn't running, and why its failed chapters did: those stay in it, left alone until the user
 * asks for them again. Both are kept across restarts, outside backups.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadQueue(
    private val context: Context,
    private val downloadPreferences: DownloadPreferences,
    preferenceStore: PreferenceStore,
) {
    /** Whether the user paused it. */
    val paused = preferenceStore.getBoolean(Preference.appStateKey("neiro_queue_paused"), false)

    internal val isOutOfSpace = preferenceStore.getBoolean(Preference.appStateKey("neiro_queue_no_space"), false)

    private val stored = preferenceStore.getObjectFromString<Map<Long, String?>>(
        key = Preference.appStateKey("neiro_queue_failures"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { runCatching { Json.decodeFromString<Map<Long, String?>>(it) }.getOrDefault(emptyMap()) },
    )

    private val _failures = MutableStateFlow<Map<Long, String?>>(emptyMap())

    /** The source's or the system's own message for each failed chapter in the queue, by id; null when it gave none. */
    val failures: StateFlow<Map<Long, String?>> = _failures.asStateFlow()

    private val _mobileData = MutableStateFlow<Set<Long>>(emptySet())

    /** The chapters that may be downloaded without Wi-Fi, by id: until there is Wi-Fi, or the app's process ends. */
    val mobileData: StateFlow<Set<Long>> = _mobileData.asStateFlow()

    /** The chapters the downloader keeps to in this run; null for all. */
    @Volatile
    private var limit: Set<Long>? = null

    private val restored = CompletableDeferred<Unit>()

    /** What made the downloader stop since it was last started. */
    @Volatile
    internal var held: QueueWait? = null
        private set

    /** Replaced by tests, as those below. */
    internal var connection: () -> NetworkState = { context.activeNetworkState() }

    /** All there are. In the background Android can keep the one in use from the app, as if there were none. */
    internal var connections: () -> List<NetworkState> = ::allConnections

    internal var connectionChanges: () -> Flow<Unit> = ::networkChanges

    /** What tells one connection from the next. */
    internal var activeNetwork: () -> Any? = { context.connectivityManager.activeNetwork }

    /** Has the system look whether its connection still leads anywhere, which it otherwise finds out much later. */
    internal var checkConnection: () -> Unit = {
        val manager = context.connectivityManager
        manager.activeNetwork?.let { manager.reportNetworkConnectivity(it, false) }
    }

    /** How long that look can take. */
    internal var checkTime = 15.seconds

    /** How long it can take until the system and the app agree on a lost connection. */
    internal var settleTime = 3.seconds

    /** The free bytes where downloads go; null when that can't be told. Mihon's look can't for a folder picked. */
    internal var freeSpace: () -> Long? = {
        DownloadLocation.graph().storageManager.getDownloadsDirectory()?.let { folder ->
            DiskUtil.getAvailableStorageSpace(folder).takeIf { it >= 0 }
                ?: SafMusicFiles(context).freeSpace(folder.uri.toString(), ".nomedia")
        }
    }

    internal var isMoveStuck: () -> Boolean = { DownloadLocation.graph().ownDownloads.state.value is MoveState.Stuck }

    private fun isFull() = freeSpace()?.let { it < MIN_DISK_SPACE } == true

    /** Whether the work is to wait for Wi-Fi. */
    internal val needsWifi get() = downloadPreferences.downloadOnlyOverWifi.get() && mobileData.value.isEmpty()

    private fun lacksWifi() = downloadPreferences.downloadOnlyOverWifi.get() && !connection().isWifi

    /** What is wrong with the connection the app has. */
    internal fun network(): QueueWait? {
        val connection = connection()
        return when {
            !connection.isOnline -> missing() ?: QueueWait.NETWORK
            needsWifi && !connection.isWifi -> QueueWait.WIFI
            else -> null
        }
    }

    /** What the phone has no connection for, though the app may not have it now. */
    private fun missing(): QueueWait? {
        val online = connections().filter { it.isOnline }
        return when {
            online.isEmpty() -> QueueWait.NETWORK
            needsWifi && online.none { it.isWifi } -> QueueWait.WIFI
            else -> null
        }
    }

    internal var notes = QueueNotes(
        system = QueueNotifications(context, SecurityPreferences(preferenceStore)),
        said = preferenceStore.getString(Preference.appStateKey("neiro_queue_said"), ""),
        network = { if (connection().isOnline) network() else missing() },
        networkChanges = { connectionChanges() },
        pending = ::pending,
    )

    /** Notifies of what the queue waits for, or takes that away. */
    internal var say: (QueueWait?) -> Unit = { wait -> notes.say(wait?.let(QueueStatus::Waiting)) }

    internal var message: suspend (StringResource) -> Unit = {
        withContext(Dispatchers.Main) { context.toast(it) }
    }

    /** What the last message said; null once the queue has run. */
    private var told: QueueStatus? = null

    /** Whether the queue is what the user looks at, which says all of this itself. */
    @Volatile
    private var isSeen = false

    @Volatile
    private var queued: StateFlow<List<Download>>? = null

    /** What is still to be downloaded. */
    private fun pending(): List<Download> = queued?.value.orEmpty().filterNot { it.chapter.id in failures.value }

    /** What keeps any chapter from being downloaded now, as far as it can be told beforehand. */
    fun obstacle(): QueueWait? = when {
        DownloadLocation.isGone() -> QueueWait.FOLDER
        DownloadLocation.isMoving() -> if (isMoveStuck()) QueueWait.MOVE_STUCK else QueueWait.MOVE
        else -> network()
    }

    /** With these the system starts the work once [network] has nothing against it. */
    fun constraints(isForWifi: Boolean): Constraints {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        if (isForWifi) {
            request.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        }
        // Up to Android 8 only the type counts, and there is none for Wi-Fi: the worker looks for itself
        return Constraints.Builder().setRequiredNetworkRequest(request.build(), NetworkType.CONNECTED).build()
    }

    /** The downloader stopped for [wait]; null: it is about to start. */
    internal fun hold(wait: QueueWait?) {
        held = wait
        isOutOfSpace.set(wait == QueueWait.SPACE)
        if (wait == null) {
            told = null
            notes.started()
            // The wait may have been hours, after which the addresses of the pages are no longer good
            queued?.value?.forEach { it.pages = null }
        }
        // For that one the app asks
        val isAsked = wait == QueueWait.FOLDER && DownloadLocation.holdsBack()
        if (!isAsked) say(wait)
    }

    /** From Mihon's stop of a paused downloader, which is also how it stops with none left for this run. */
    fun sayPaused() {
        if (paused.get()) notes.say(QueueStatus.Paused)
    }

    /** From Mihon's start of downloads: the work for [queue] starts later when there is no connection for it. */
    fun starting(queue: List<Download>) {
        if (queue.any(::isPending)) say(network())
    }

    /**
     * The user asked for one of [queue]. Says why it isn't downloaded, once for each reason; [isStarted]: the downloader
     * looks for space again.
     */
    suspend fun asked(queue: List<Download>, isStarted: Boolean) {
        if (isSeen) return
        val status = withContext(Dispatchers.IO) { status(queue, isRunning = true, paused.get()) }
        val wait = (status as? QueueStatus.Waiting)?.wait
        // The app asks for the folder
        if (wait == QueueWait.FOLDER || (isStarted && wait == QueueWait.SPACE) || status == told) return
        told = status
        if (status == QueueStatus.Paused || wait != null) status.text?.let { message(it) }
    }

    /** The queue came in sight, or went. */
    internal fun seen(isSeen: Boolean) {
        this.isSeen = isSeen
        notes.seen(isSeen)
    }

    suspend fun awaitRestored() = restored.await()

    /** From the downloader once its [queue] is restored: marks those that had failed, then follows it for good. */
    suspend fun follow(queue: StateFlow<List<Download>>) {
        _failures.value = withContext(Dispatchers.IO) { stored.get() }
        queue.value.forEach { if (it.chapter.id in failures.value) it.status = Download.State.ERROR }
        queued = queue
        restored.complete(Unit)
        withContext(Dispatchers.Default) {
            launch {
                mobileData.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { isUsed ->
                    if (isUsed) connectionChanges().collect { val _ = endOnWifi() }
                }
            }
            queue.collect { downloads ->
                // There is nothing left that the pause was for
                if (downloads.isEmpty() && paused.get()) paused.set(false)
                if (failures.value.isNotEmpty() || mobileData.value.isNotEmpty()) {
                    change { kept ->
                        val ids = queue.value.mapTo(HashSet()) { it.chapter.id }
                        _mobileData.update { it intersect ids }
                        kept.filterKeys { it in ids }
                    }
                }
                notes.changed()
            }
        }
    }

    /** One try of a chapter, begun on the connection [network]. */
    private class Try(val network: Any?, val isAgain: Boolean)

    private val tries = ConcurrentHashMap<Long, Try>()

    private class TryAgainException : Exception()

    /** Runs [block], which downloads [download] or has it [failed]; again when the connection is what went wrong. */
    internal suspend fun trying(download: Download, block: suspend () -> Unit) {
        val id = download.chapter.id
        try {
            while (true) {
                if (isFull()) throw QueueWaitException(QueueWait.SPACE)
                tries[id] = Try(activeNetwork(), isAgain = tries.containsKey(id))
                try {
                    block()
                    break
                } catch (_: TryAgainException) {
                    // It has waited
                }
            }
        } finally {
            tries -= id
        }
        if (download.status == Download.State.DOWNLOADED) notes.finished()
    }

    /**
     * Notes that [download] failed with [error]. Throws a [QueueWaitException] instead when that is no fault of the
     * chapter's, a [TryAgainException] when it may not be, and the cancellation when it was only stopped.
     */
    suspend fun failed(download: Download, error: Throwable?) {
        currentCoroutineContext().ensureActive()
        if (error is QueueWaitException || error is TryAgainException) throw error
        val id = download.chapter.id
        throwObstacle()
        val current = tries[id]
        if (current != null && (error.isOfConnection || activeNetwork() != current.network)) {
            checkConnection()
            // The worker stops the downloads meanwhile when there is no connection
            delay(checkTime)
            throwObstacle()
            // To blame is the chapter whose second try fails too, on one connection from start to end
            if (!current.isAgain || activeNetwork() != current.network) throw TryAgainException()
        }
        // Removed meanwhile, which is about to cancel this
        if (queued?.value?.contains(download) == false) throw CancellationException()
        change { it + (id to error?.message) }
        notes.failed(download, error?.message)
        _mobileData.update { it - id }
        // The next try may be hours later, when these addresses are no longer good
        download.pages = null
    }

    private fun throwObstacle() {
        val wait = obstacle() ?: QueueWait.SPACE.takeIf { isFull() } ?: return
        throw QueueWaitException(wait)
    }

    /** What went wrong with the first page of [download] that did. */
    fun pageError(download: Download): Throwable? =
        download.pages?.firstNotNullOfOrNull { (it.status as? Page.State.Error)?.error }

    /** Puts the failed ones of [downloads] back in the queue, where they are; all of them when [chapterIds] is null. */
    internal fun retry(downloads: List<Download>, chapterIds: Collection<Long>?) {
        val again = downloads.filter {
            it.status == Download.State.ERROR && (chapterIds == null || it.chapter.id in chapterIds)
        }
        again.forEach { it.status = Download.State.QUEUE }
        change { failures -> failures - again.mapTo(HashSet()) { it.chapter.id } }
    }

    /** Whether [download] is still to be downloaded: a failed one isn't, until the user asks for it again. */
    fun isPending(download: Download): Boolean =
        download.status != Download.State.ERROR && download.status != Download.State.DOWNLOADED

    /**
     * The downloads of [queue] for the run that starts. Without Wi-Fi, when it takes that, only [mobileData]. None when
     * the user or the move paused it since the worker looked: both do so before they stop what runs.
     */
    internal fun toRun(queue: List<Download>): List<Download> {
        if (paused.get() || DownloadLocation.isMoving()) return emptyList()
        limit = if (lacksWifi()) mobileData.value else null
        return queue.filter { isPending(it) && mayRun(it) }
    }

    /** Whether [download] is one for this run. */
    internal fun mayRun(download: Download): Boolean = limit?.contains(download.chapter.id) ?: true

    internal fun useMobileData(chapterIds: Collection<Long>) = _mobileData.update { it + chapterIds }

    /** The worker sees it and waits for Wi-Fi. */
    internal fun stopMobileData() = _mobileData.update { emptySet() }

    /** Forgets the chapters for mobile data that are done; whether [queue] has any left to download, for it or not. */
    internal fun hasLeft(queue: List<Download>): Boolean {
        val left = queue.filter(::isPending).mapTo(HashSet()) { it.chapter.id }
        _mobileData.update { it intersect left }
        return left.isNotEmpty()
    }

    /** Ends the use of mobile data once it isn't needed; true when the run is still limited to its chapters. */
    internal fun endOnWifi(): Boolean {
        if (lacksWifi() || !connection().isOnline) return false
        stopMobileData()
        return limit != null
    }

    @Synchronized
    private fun change(change: (Map<Long, String?>) -> Map<Long, String?>) {
        val changed = change(_failures.value)
        if (changed == _failures.value) return
        _failures.value = changed
        stored.set(changed)
        notes.keep(changed.keys)
    }

    /** What [queue] does, [running] being whether its worker is. */
    fun status(queue: Flow<List<Download>>, running: Flow<Boolean>): Flow<QueueStatus> = combine(
        queue,
        running,
        paused.changes(),
        failures,
        merge(
            connectionChanges(),
            downloadPreferences.downloadOnlyOverWifi.changes(),
            isOutOfSpace.changes(),
            mobileData,
            LibraryUpdateProgress.progress.map { it.isNotEmpty() }.distinctUntilChanged(),
            DownloadLocation.picks,
            DownloadLocation.graph().storagePreferences.downloadsMove.changes(),
            DownloadLocation.graph().ownDownloads.state.map { it is MoveState.Stuck }.distinctUntilChanged(),
        ).onStart { emit(Unit) },
    ) { downloads, isRunning, isPaused, _, _ -> status(downloads, isRunning, isPaused) }
        .distinctUntilChanged()
        .let(::settled)
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    /** [statuses] without a connection that is lost for a moment, and without the time Android takes to start the work. */
    internal fun settled(statuses: Flow<QueueStatus>): Flow<QueueStatus> = flow {
        var isFirst = true
        emitAll(
            statuses.transformLatest { status ->
                when ((status as? QueueStatus.Waiting)?.wait) {
                    QueueWait.NETWORK, QueueWait.WIFI -> if (!isFirst) delay(500.milliseconds)
                    QueueWait.SYSTEM -> {
                        emit(QueueStatus.Running)
                        delay(START_TIME)
                    }
                    else -> Unit
                }
                isFirst = false
                emit(status)
            },
        )
    }

    internal fun status(queue: List<Download>, isRunning: Boolean, isPaused: Boolean): QueueStatus {
        if (queue.isEmpty()) return QueueStatus.Empty
        if (queue.none(::isPending)) return QueueStatus.Failed
        if (isPaused) return QueueStatus.Paused
        val obstacle = obstacle()
        return when {
            obstacle != QueueWait.FOLDER && isOutOfSpace.get() -> QueueStatus.Waiting(QueueWait.SPACE)
            obstacle != null -> QueueStatus.Waiting(obstacle)
            !isRunning && held != QueueWait.SYSTEM && LibraryUpdateProgress.progress.value.isNotEmpty() ->
                QueueStatus.Queued
            !isRunning -> QueueStatus.Waiting(QueueWait.SYSTEM)
            mobileData.value.isNotEmpty() && lacksWifi() -> QueueStatus.MobileData
            else -> QueueStatus.Running
        }
    }

    @Suppress("DEPRECATION")
    private fun allConnections(): List<NetworkState> {
        val manager = context.connectivityManager
        return manager.allNetworks.mapNotNull(manager::getNetworkCapabilities)
            .filter { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
            .map {
                NetworkState(
                    isConnected = true,
                    isValidated = it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    isWifi = it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                )
            }
    }

    /** Emits soon after the connection changed: at once the system still gives the old state. */
    @OptIn(FlowPreview::class)
    private fun networkChanges(): Flow<Unit> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(Unit)
            }

            override fun onLost(network: Network) {
                trySend(Unit)
            }
        }
        context.connectivityManager.registerDefaultNetworkCallback(callback)
        awaitClose { context.connectivityManager.unregisterNetworkCallback(callback) }
    }.debounce(300.milliseconds)

    private companion object {
        /** As much as Mihon's downloader wants to start a chapter. */
        const val MIN_DISK_SPACE = 200L * 1024 * 1024

        /** After a lost connection too, once it is back. Work that hasn't started by then is kept from it. */
        val START_TIME = 15.seconds

        /** Whether it is a connection that broke or wasn't made, not an answer nor a file. */
        val Throwable?.isOfConnection: Boolean
            get() = generateSequence(this) { it.cause }.take(10).any {
                it is UnknownHostException || it is SocketException || it is InterruptedIOException ||
                    it is SSLException || it is EOFException || it is ProtocolException ||
                    it is StreamResetException || it is ConnectionShutdownException
            }
    }
}
