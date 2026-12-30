package neiro.updates

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.await
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.util.system.isOnline
import eu.kanade.tachiyomi.util.system.isRunning
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.library.HiddenSeries
import neiro.library.LibraryUpdateProgress
import neiro.track.AutoTracking
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.SourceNotInstalledException
import tachiyomi.domain.updates.service.UpdatesPreferences
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** The library update running in this process. */
@Immutable
data class RunningUpdate(
    /** The id of its record; null without one. */
    val run: Long?,
    val total: Int,
    val done: Int = 0,
    val failed: Int = 0,
    /** The series being checked right now, by id with their titles. */
    val current: List<Pair<Long, String>> = emptyList(),
    /** Whether it checks so many series of one source that Mihon warns about it. */
    val large: Boolean = false,
)

/**
 * Follows Mihon's library update job: records what it does in [UpdateStore], publishes the one running ([running]), and
 * starts it for chosen series ([retry]) or for the rest of a stopped update ([resume]).
 *
 * `LibraryUpdateWorker` calls in here at each step. Nothing it calls throws but a cancellation: an update goes on
 * without its record.
 */
@Inject
@SingleIn(AppScope::class)
class UpdateRuns(
    private val context: Context,
    private val store: UpdateStore,
    private val autoTracking: Lazy<AutoTracking>,
) {
    private val state = MutableStateFlow<RunningUpdate?>(null)

    /** The update running now; null while none runs. */
    val running: StateFlow<RunningUpdate?> = state.asStateFlow()

    /** Held while an update is being started from here. */
    private val starting = Mutex()

    /** One job's update. Two can overlap: Android starts a new one while a cancelled one still winds down. */
    private class Session : AbstractCoroutineContextElement(Session) {
        /** The record it writes to. */
        @Volatile
        var run: Long? = null

        /** Series it had already checked before it was stopped, and how many of them failed. */
        @Volatile
        var before = 0

        @Volatile
        var failedBefore = 0

        @Volatile
        var retrying = false

        @Volatile
        var cancelled = false

        /** The series whose connection failed, and whether that counted as a failure of theirs. */
        val unconnected = ConcurrentHashMap<Long, Boolean>()

        companion object Key : CoroutineContext.Key<Session>
    }

    /** The updates running now, by job. */
    private val sessions = ConcurrentHashMap<UUID, Session>()

    /** The one [running] shows. */
    @Volatile
    private var shown: Session? = null

    @Volatile
    private var large = false

    private fun show(session: Session, queue: List<LibraryManga>) {
        shown = session
        state.value = RunningUpdate(
            run = session.run,
            total = session.before + queue.size,
            done = session.before,
            failed = session.failedBefore,
            large = large,
        )
    }

    private fun end(worker: UUID, session: Session) {
        sessions.remove(worker, session)
        if (shown === session) {
            shown = null
            state.value = null
        }
    }

    /**
     * The queue of an update that goes on: the series left of the record [worker] was started with ([KEY]) or of its
     * own earlier try, which Android stopped. Null for a new update.
     */
    suspend fun resumed(worker: ListenableWorker, library: List<LibraryManga>): List<LibraryManga>? {
        val session = Session()
        sessions[worker.id] = session
        large = false
        // Also when it is stopped before [track]
        val _ = currentCoroutineContext().job.invokeOnCompletion { end(worker.id, session) }
        val asked = worker.inputData.getLong(KEY, NONE)
        val queue = recorded("resume") {
            val now = now()
            val id = asked.takeIf { it != NONE }
                ?: store.open(worker.id.toString(), since = now - RESUME_WITHIN.inWholeMilliseconds)
                ?: return@recorded null
            val left = store.resume(id, now)
            val summary = store.runs(emptySet()).firstOrNull { it.id == id }
            session.run = id
            session.retrying = summary == null
            session.before = summary?.checked ?: 0
            session.failedBefore = summary?.failed ?: 0
            library.filter { it.id in left }.sortedBy { it.manga.title }
        } ?: emptyList<LibraryManga>().takeIf { asked != NONE }
        if (queue != null) show(session, queue)
        return queue
    }

    /** Records a new update of [queue], which leaves out [skipped] with Mihon's reasons. */
    suspend fun started(
        worker: ListenableWorker,
        categoryId: Long,
        queue: List<LibraryManga>,
        skipped: List<Pair<Manga, String?>>,
    ) {
        val session = sessions[worker.id] ?: return
        val cause = when {
            LibraryUpdateWorker.WORK_NAME_AUTO in worker.tags -> RunCause.Automatic
            categoryId != -1L -> RunCause.Category
            else -> RunCause.Manual
        }
        session.run = recorded("start") {
            store.start(
                cause = cause,
                work = worker.id.toString(),
                queue = queue.map { it.id },
                skipped = skipped.map { (manga, reason) ->
                    manga.id to SkipReason.stored(reason) { context.stringResource(it) }
                },
                now = now(),
            )
        }
        show(session, queue)
        if (queue.isEmpty() && cause != RunCause.Automatic) {
            withContext(Dispatchers.Main) { UpdateNotices.say(context, MR.strings.neiro_updates_nothing) }
        }
    }

    /** Runs [update] over [queue], publishing it as [running], and records how it ended. */
    suspend fun <T> track(worker: ListenableWorker, queue: List<LibraryManga>, update: suspend () -> T): T {
        val session = sessions[worker.id] ?: Session()
        var end = RunState.Broken
        return try {
            withContext(session) { LibraryUpdateProgress.track(queue, update) }.also { end = RunState.Done }
        } catch (e: CancellationException) {
            val byApp = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                worker.stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP
            end = if (session.cancelled || byApp) RunState.Cancelled else RunState.Paused
            throw e
        } finally {
            val reason = if (end == RunState.Paused && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                worker.stopReason
            } else {
                null
            }
            withContext(NonCancellable) {
                recorded("new tracker ids") { autoTracking.value.lineUpNew() }
                session.run?.let { run ->
                    recorded("end") {
                        if (end == RunState.Paused) {
                            // Losing the connection fails a few series before Android stops the job
                            val failed = session.unconnected.toMap()
                            store.requeue(run, failed.keys, failed.filterValues { it }.keys)
                        }
                        store.finish(run, end, reason, now())
                    }
                }
            }
            end(worker.id, session)
        }
    }

    /** What the progress notification shows, more often than it does. */
    fun progress(current: List<Manga>, done: Int) {
        val before = shown?.before ?: return
        state.update { it?.copy(done = before + done, current = current.map { manga -> manga.id to manga.title }) }
    }

    /** The update about to start has so many series of one source that Mihon warns about it. */
    fun large() {
        large = true
    }

    suspend fun checked(manga: Manga, newChapters: Int) {
        val run = currentCoroutineContext()[Session]?.run ?: return
        recorded("result") { store.checked(run, manga.id, newChapters, now()) }
    }

    /**
     * [manga] failed with [error]. Mihon catches the update's own cancellation there too (some sources turn it into an
     * error): such a series is still to check. A retry's failure and one without a connection say nothing about whether
     * the series keeps failing, so they don't count towards that.
     */
    suspend fun failed(manga: Manga, error: Throwable) {
        if (!currentCoroutineContext().isActive) return
        val session = currentCoroutineContext()[Session] ?: return
        if (shown === session) state.update { it?.copy(failed = it.failed + 1) }
        val run = session.run ?: return
        recorded("failure") {
            val counts = !session.retrying && context.isOnline()
            if (generateSequence(error) { it.cause }.take(MAX_CAUSES).any { it is IOException }) {
                session.unconnected[manga.id] = counts
            }
            store.failed(run, manga.id, message(error), now(), counts)
        }
    }

    private fun message(error: Throwable): String = when (error) {
        is NoChaptersException -> context.stringResource(MR.strings.no_chapters_error)
        is SourceNotInstalledException -> context.stringResource(MR.strings.loader_not_implemented_error)
        else -> with(context) { error.formattedMessage }
    }

    /**
     * How many failures the running update notifies about: those in its record, also from before it was stopped, or
     * [failed] without one. Not the series of locked views, and none when the user retries from the app.
     */
    suspend fun failures(failed: List<Pair<Manga, String?>>): Int {
        val session = currentCoroutineContext()[Session]
        if (session?.retrying == true) return 0
        val ids = session?.run
            ?.let { run ->
                recorded("failures") { store.results(run) }
                    ?.filter { it.status == SeriesStatus.Failed }
                    ?.map { it.mangaId }
            }
            ?: failed.map { it.first.id }
        return HiddenSeries.awaitNotifiable(ids) { it }.size
    }

    /** The user cancels the running update. */
    fun cancelling() {
        sessions.values.forEach { it.cancelled = true }
    }

    /**
     * Updates the series [ids] only, whatever the update restrictions say. Returns false, doing nothing, while an
     * update runs or is about to.
     */
    suspend fun retry(ids: Collection<Long>): Boolean = starting.withLock {
        if (ids.isEmpty() || queued()) return false
        val id = recorded("retry") { store.start(RunCause.Retry, "", ids.toList(), emptyList(), now()) } ?: return false
        launch(id).also { started -> if (!started) store.delete(id) }
    }

    /** Goes on with the stopped update [run]. Returns false, doing nothing, while an update runs. */
    suspend fun resume(run: RunSummary): Boolean = starting.withLock {
        // To the end once begun: leaving the screen halfway would leave no automatic update scheduled
        withContext(NonCancellable) { goOn(run) }
    }

    private suspend fun goOn(run: RunSummary): Boolean {
        val work = context.workManager
        if (running.value != null || work.isRunning(LibraryUpdateWorker.TAG)) return false
        // Android may have the stopped job waiting to start again, which this replaces
        work.cancelUniqueWork(LibraryUpdateWorker.WORK_NAME_MANUAL).await()
        if (!launch(run.id)) return false
        if (run.cause == RunCause.Automatic && run.state != RunState.Cancelled) {
            // It would start as a whole new update after this one: the next is an interval from now instead
            work.cancelUniqueWork(LibraryUpdateWorker.WORK_NAME_AUTO).await()
            LibraryUpdateWorker.setupTask(context)
        }
        return true
    }

    private suspend fun queued(): Boolean = running.value != null ||
        context.workManager.isRunning(LibraryUpdateWorker.TAG) ||
        manualWork().first().any { !it.state.isFinished }

    private fun manualWork() =
        context.workManager.getWorkInfosForUniqueWorkFlow(LibraryUpdateWorker.WORK_NAME_MANUAL)

    /** Starts the job on the record [run], and returns once WorkManager has it, so a second tap finds it. */
    private suspend fun launch(run: Long): Boolean {
        if (!LibraryUpdateWorker.startNow(context.workManager, run = run)) return false
        withTimeoutOrNull(2.seconds) { manualWork().first { works -> works.any { !it.state.isFinished } } }
        return true
    }

    suspend fun cancel() = LibraryUpdateWorker.stop(context)

    @IgnorableReturnValue
    private suspend fun <T : Any> recorded(what: String, block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Library update record: $what failed" }
        null
    }

    companion object {
        /** The update job's input: the id of the recorded update it goes on with. */
        const val KEY = "neiro_run"

        private const val NONE = -1L

        /** Causes can go in a circle. */
        private const val MAX_CAUSES = 10

        /** A stopped update older than this starts over instead of checking only the rest. */
        private val RESUME_WITHIN = 12.hours

        private fun now() = Clock.System.now().toEpochMilliseconds()

        /** For Mihon's code, which calls it without a graph. */
        val instance: UpdateRuns by lazy { updatesGraph().updateRuns }
    }
}

@ContributesTo(AppScope::class)
interface NeiroUpdatesGraph {
    val updateRuns: UpdateRuns
    val updateStore: UpdateStore
    val updateFilter: UpdateFilter
    val updateSchedule: UpdateSchedule
    val updateGrouping: UpdateGrouping
    val newChapters: NewChapters
    val updatesPreferences: UpdatesPreferences
}

internal fun updatesGraph() = Injekt.get<Application>().metroGraph<NeiroUpdatesGraph>()
