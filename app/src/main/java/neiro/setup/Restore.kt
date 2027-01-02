package neiro.setup

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.backup.BackupDecoder
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.backup.BackupErrors
import neiro.data.db.NeiroDb
import neiro.discover.DiscoverGraph
import neiro.downloads.StartFolder
import neiro.home.HomePreferences
import neiro.look.LookDraft
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.LocalDateTime
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What is wrong with a file picked as a backup, and the [details] in plain words: what was thrown is in the log. */
enum class FileProblem(val title: StringResource, val details: StringResource) {
    UNREADABLE(MR.strings.neiro_restore_unreadable, MR.strings.neiro_restore_unreadable_details),
    NOT_A_BACKUP(MR.strings.neiro_restore_not_a_backup, MR.strings.neiro_restore_not_a_backup_details),
    DAMAGED(MR.strings.neiro_restore_damaged, MR.strings.neiro_restore_damaged_details),
    JSON(MR.strings.neiro_restore_json, MR.strings.neiro_restore_json_details),
    ;

    companion object {
        /** What a file that starts with [head] is when it can't be read as a backup. */
        internal fun of(head: ByteArray): FileProblem = when {
            head.size >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte() -> DAMAGED
            head.firstOrNull() == '{'.code.toByte() -> JSON
            else -> NOT_A_BACKUP
        }
    }
}

/** Where a restore is, until the user has seen its end. */
enum class RestoreStage { NONE, RUNNING, RESTORED, STOPPED }

/**
 * What the user is shown. [saved] says that one was started or how it ended. It runs once its worker [hasBegun]: work that
 * is gone ([hasWork], null until that is known) or [hasWaited] too long without is one that stopped.
 */
internal fun restoreStage(
    saved: RestoreStage,
    isStarting: Boolean,
    hasWork: Boolean?,
    hasBegun: Boolean,
    hasWaited: Boolean,
): RestoreStage = when {
    isStarting -> RestoreStage.RUNNING
    saved != RestoreStage.RUNNING || hasBegun -> saved
    hasWork == false || hasWaited -> RestoreStage.STOPPED
    else -> RestoreStage.RUNNING
}

/** How much is done, 0 to 1, and about how long the rest takes, null while there is little to tell it from or to wait. */
data class RestoreProgress(val share: Float = 0f, val minutesLeft: Int? = null)

/** The minutes left after [elapsed] for the first [share] of it. */
internal fun minutesLeft(elapsed: Duration, share: Float): Int? {
    if (share < 0.1f) return null
    val left = elapsed * ((1 - share) / share).toDouble()
    return if (left > 1.minutes) ceil(left / 1.minutes).toInt() else null
}

@BindingContainer
@ContributesTo(AppScope::class)
object StartFolderBindings {

    /** Made when a picker opens, not with the download queue. */
    @Provides
    fun providesStartFolder(restore: Lazy<Restore>): StartFolder = StartFolder { restore.value.startFolder() }
}

/** Mihon's restore of a backup, wherever it was started: how far it is and how it ended. */
@OptIn(ExperimentalCoroutinesApi::class)
@Inject
@SingleIn(AppScope::class)
class Restore(
    private val context: Context,
    private val decoder: BackupDecoder,
    private val files: RestoreFiles,
    private val folder: OtherFolder,
    private val db: NeiroDb,
    private val homePreferences: HomePreferences,
    preferenceStore: PreferenceStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val atWork: Flow<Boolean> =
        context.workManager.getWorkInfosByTagFlow(BackupRestoreWorker::class.java.name)
            .map { infos -> infos.any { !it.state.isFinished } }

    private val saved = preferenceStore.getEnum(Preference.appStateKey("neiro_restore_stage"), RestoreStage.NONE)

    /** From its start until its worker began. */
    private val starting = MutableStateFlow(false)

    /** The worker is at it in this process. */
    private val begun = MutableStateFlow(false)

    /** Nothing began for a while, though the app is open. */
    private val waited = combine(starting, begun) { starting, begun -> starting || begun }.transformLatest { isFine ->
        emit(false)
        if (!isFine) {
            delay(LONGEST_WAIT)
            emit(true)
        }
    }

    val stage: StateFlow<RestoreStage> = combine(
        saved.changes(),
        starting,
        atWork.map<Boolean, Boolean?> { it }.onStart { emit(null) },
        begun,
        waited,
        ::restoreStage,
    ).stateIn(scope, SharingStarted.WhileSubscribed(5_000), saved.get())

    /** Whether one runs or its end wasn't seen yet. */
    val isOpen: Boolean get() = starting.value || saved.get() != RestoreStage.NONE

    /** Whether the user has its page before them, and needs no notification of how it ended. */
    val isSeen: Boolean get() = isOpen && AppInFront.isIt

    private val _progress = MutableStateFlow(RestoreProgress())
    val progress: StateFlow<RestoreProgress> = _progress.asStateFlow()

    private var beganAt = TimeSource.Monotonic.markNow()

    /** A file is looked through: a large one takes a while. */
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _problem = MutableStateFlow<FileProblem?>(null)

    /** Why the file picked last isn't being restored. */
    val problem: StateFlow<FileProblem?> = _problem.asStateFlow()

    private val _reason = MutableStateFlow<String?>(null)

    /** Why it stopped, null when the user did it. */
    val reason: StateFlow<String?> = _reason.asStateFlow()

    /** How many entries of its error log nobody looked at. */
    val failed = preferenceStore.getInt(Preference.appStateKey("neiro_restore_failed"), 0)

    val log = preferenceStore.getString(Preference.appStateKey("neiro_restore_log"), "")

    /** The backup being restored, or restored last until its end was seen, and what of it. */
    private val file = preferenceStore.getString(Preference.appStateKey("neiro_restore_file"), "")
    private val parts = preferenceStore.getString(Preference.appStateKey("neiro_restore_parts"), "")

    /** When that backup was made, if its name says so. Kept, as a copy of it has another name. */
    private val madeThen = preferenceStore.getString(Preference.appStateKey("neiro_restore_made"), "")
    val made: Flow<LocalDateTime?> = madeThen.changes().map { it.ifEmpty { null }?.let(LocalDateTime::parse) }

    /** The folder that backup is in, if it is one of this app's: another's is no place for its downloads. */
    private val place = preferenceStore.getString(Preference.appStateKey("neiro_restore_place"), "")

    private var checkJob: Job? = null
    internal var startJob: Job? = null
        private set
    private var clearing: Job? = null

    /** How many series there are in the library. */
    val series: Flow<Int> = db.followed("manga").map {
        db.queryOne("SELECT COUNT(*) FROM manga WHERE user_favorite_at IS NOT NULL") { getLong(0) }?.toInt() ?: 0
    }

    /** Restores all of the backup [uri], or says what is wrong with it. */
    fun check(uri: Uri) {
        checkJob?.cancel()
        _problem.value = null
        _checking.value = true
        checkJob = scope.launch {
            try {
                val problem = problemWith(uri)
                ensureActive()
                _problem.value = problem
                if (problem == null) start(uri, RestoreOptions())
            } finally {
                // Another file may have been picked meanwhile
                if (isActive) _checking.value = false
            }
        }
    }

    /** Restores [options] of the backup [uri], which can be read. The page over the app ([RestoreHost]) takes it from there. */
    @Synchronized
    fun start(uri: Uri, options: RestoreOptions) {
        if (starting.value) return
        starting.value = true
        _progress.value = RestoreProgress()
        _reason.value = null
        // For [again], however early it stops
        val isAnother = uri.toString() != file.get()
        if (isAnother) {
            place.set(ownFolderOf(uri).orEmpty())
            madeThen.delete()
        }
        file.set(uri.toString())
        parts.set(options.asBooleanArray().joinToString(","))
        // The backup's colours win
        LookDraft.drop()
        startJob = scope.launch {
            try {
                // One cancelled just now ends first
                clearing?.join()
                if (isAnother) files.nameOf(uri)?.let(::madeAt)?.let { madeThen.set(it.toString()) }
                val _ = withTimeoutOrNull(LONGEST_WAIT) { begun.first { !it } }
                val lasting = files.lasting(uri)
                enqueue(lasting, options)
                val isUnderWay = withTimeoutOrNull(LONGEST_WAIT) {
                    combine(begun, saved.changes()) { begun, saved -> begun || saved != RestoreStage.RUNNING }
                        .first { it }
                }
                if (isUnderWay == null) onStopped(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _reason.value = BackupErrors.reported(e, uri)
                saved.set(RestoreStage.STOPPED)
            } finally {
                if (isActive) starting.value = false
            }
        }
    }

    @Synchronized
    private fun CoroutineScope.enqueue(lasting: Uri, options: RestoreOptions) {
        ensureActive()
        file.set(lasting.toString())
        saved.set(RestoreStage.RUNNING)
        // One that waits and never began
        BackupRestoreWorker.stop(context.workManager)
        BackupRestoreWorker.start(context.workManager, lasting, options)
    }

    /** Restores the backup restored last again: what is in already is merged by address and source. */
    fun again() {
        val options = parts.get().split(",").map { it.toBoolean() }.toBooleanArray()
        start(file.get().toUri(), RestoreOptions.fromBooleanArray(options))
    }

    /** Stops it for the user at once, however long the worker takes. */
    @Synchronized
    fun cancel() {
        startJob?.cancel()
        starting.value = false
        _reason.value = null
        saved.set(RestoreStage.STOPPED)
        BackupRestoreWorker.stop(context.workManager)
    }

    /** The user has seen how it ended. */
    fun seen() {
        saved.set(RestoreStage.NONE)
        // It may still wait to begin
        BackupRestoreWorker.stop(context.workManager)
        val last = file.get().ifEmpty { null }?.toUri()
        file.delete()
        parts.delete()
        madeThen.delete()
        clearing = scope.launch {
            files.clear(last)
            folder.letGo()
        }
    }

    /** How many series the backup [uri] has, null when it can't be read. */
    internal fun count(uri: Uri): Int? = try {
        decoder.decodeMetadata(uri).entryCount
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e)
        null
    }

    fun problemSeen() {
        _problem.value = null
    }

    /** Where the folder picker opens: at this app's folder the backup came from. */
    fun startFolder(): Uri? = place.get().ifEmpty { null }?.toUri()

    private fun ownFolderOf(uri: Uri): String? {
        if (uri.authority != EXTERNAL_STORAGE || !DocumentsContract.isDocumentUri(context, uri)) return null
        val folder = ownFolderOf(DocumentsContract.getDocumentId(uri)) ?: return null
        return DocumentsContract.buildDocumentUri(uri.authority, folder).toString()
    }

    private fun problemWith(uri: Uri): FileProblem? {
        val head = try {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                ByteArray(2).let { it.copyOf(input.read(it).coerceAtLeast(0)) }
            }
        } catch (e: Exception) {
            val _ = BackupErrors.reported(e, uri)
            return FileProblem.UNREADABLE
        }
        return try {
            val (entries, backup) = decoder.decodeMetadata(uri)
            val isEmpty = entries == 0 && backup.backupPreferences.isEmpty() && backup.backupCategories.isEmpty()
            if (isEmpty) FileProblem.NOT_A_BACKUP else null
        } catch (e: Exception) {
            val _ = BackupErrors.reported(e, uri)
            FileProblem.of(head)
        }
    }

    /** From Mihon's `BackupRestoreWorker`: it begins, the first time or again after Android ended the app. */
    fun onBegin() {
        beganAt = TimeSource.Monotonic.markNow()
        _progress.value = RestoreProgress()
        begun.value = true
        // Else it was cancelled and that seen, just as it began
        if (saved.get() != RestoreStage.NONE) saved.set(RestoreStage.RUNNING)
    }

    /** From Mihon's `BackupNotifier`: [done] of [total] are restored. */
    fun onProgress(done: Int, total: Int) {
        val share = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
        // Its parts run side by side
        _progress.update {
            if (share >
                it.share
            ) {
                RestoreProgress(share, minutesLeft(beganAt.elapsedNow(), share))
            } else {
                it
            }
        }
    }

    /** From Mihon's `BackupNotifier`: it was cancelled or failed, with [error]. */
    fun onStopped(error: String?) {
        if (saved.get() == RestoreStage.RUNNING) {
            _reason.value = error.takeIf { it != context.stringResource(MR.strings.restoring_backup_canceled) }
            saved.set(RestoreStage.STOPPED)
        }
        begun.value = false
    }

    /** From Mihon's `BackupNotifier`: it ended, with [errors] written to [path]. */
    fun onEnd(errors: Int, path: String) {
        failed.set(errors)
        log.set(path)
        // An older Neiro's tabs
        homePreferences.carryOldTabs()
        context.metroGraph<DiscoverGraph>().discoverFill.onRestored()
        if (saved.get() != RestoreStage.NONE) saved.set(RestoreStage.RESTORED)
        begun.value = false
    }

    companion object {
        private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

        /** For a worker to begin, or a cancelled one to end. */
        private val LONGEST_WAIT = 10.seconds

        val instance: Restore by lazy { Injekt.get<Application>().metroGraph<SetupGraph>().restore }

        /** The folder of the document [id], or the one its automatic backups' folder is in, if this app made it. */
        internal fun ownFolderOf(id: String): String? {
            if (!id.substringAfterLast('/').startsWith("app.neiro")) return null
            val folder = id.substringBeforeLast('/', "").ifEmpty { return null }
            return folder.removeSuffix("/autobackup")
        }
    }
}
