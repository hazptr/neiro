package neiro.setup

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import mihon.domain.extension.interactor.GetExtensionStores
import neiro.data.db.NeiroDb
import neiro.downloads.DownloadLocation
import neiro.downloads.MoveState
import neiro.downloads.OwnDownloads
import neiro.downloads.QueueSights
import neiro.oldmusic.OldMusic
import neiro.oldmusic.OldMusicLine
import neiro.track.AutoTracking
import neiro.track.LibraryRun
import neiro.track.MetadataRefresh
import neiro.track.RefreshRun
import neiro.track.TrackingAnswers
import neiro.updates.RunningUpdate
import neiro.updates.UpdateRuns
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.storage.service.StoragePreferences

/** Something only the user can put right, or that runs because they did. */
sealed interface Need {
    data class BadFile(val problem: FileProblem) : Need
    data class Getting(val done: Int, val total: Int) : Need
    data class Updating(val done: Int, val total: Int) : Need
    data object Unreachable : Need

    /** The app may not install [sources]. */
    data class NotAllowed(val sources: List<Long>) : Need
    data class Missing(val sources: List<Long>) : Need
    data class NotDownloaded(val sources: List<Long>) : Need
    data class NoStore(val sources: List<Long>) : Need
    data class Elsewhere(val sources: List<Long>) : Need
    data class NotRestored(val count: Int) : Need

    /** The folder picked is gone, its card or the app's access to it. */
    data object FolderGone : Need

    /** The download queue stands still for want of it. */
    data object NoSpace : Need

    /** Downloads are on their way from the app's own storage to the folder picked. */
    data class Moving(val share: Float) : Need

    /** They couldn't be, for want of [space] when that is known. */
    data class NotMoved(val space: Long?) : Need
    data class OldMusic(val line: OldMusicLine) : Need
    data class LoggedOut(val trackers: Int) : Need

    /** MangaBaka goes through the library, and what came of it, which goes by itself. */
    data class Matching(val done: Int, val total: Int) : Need
    data class Matched(val count: Int, val total: Int) : Need

    /** The user is logged in to a tracker and wasn't asked about it. */
    data object Tracking : Need

    /** The sources of [count] series may have tracker links by now. */
    data class Unlinked(val count: Int) : Need

    /** Their details are fetched, and what came of it, which goes by itself. */
    data class Refreshing(val done: Int, val total: Int) : Need
    data class Refreshed(val found: Int, val total: Int) : Need

    /** It is under way, or answers what the user just did: said wherever they are. */
    val isNow: Boolean get() = this is Getting || this is BadFile ||
        this is Updating || this is Moving || (this is OldMusic && line.isNow) || this is Matching || this is Matched ||
        this is Refreshing || this is Refreshed

    val isAboutSources: Boolean
        get() = when (this) {
            is Getting, Unreachable, is NotAllowed, is Missing, is NotDownloaded, is NoStore, is Elsewhere -> true

            is BadFile, is Updating, is NotRestored, FolderGone, NoSpace, is Moving, is NotMoved,
            is OldMusic, is LoggedOut, is Matching, is Matched, Tracking,
            is Unlinked, is Refreshing, is Refreshed,
            -> false
        }

    val isAboutStorage: Boolean
        get() = this is NotRestored || this is FolderGone || this is NoSpace ||
            this is NotMoved || this is OldMusic

    /** The download queue doesn't go on before the user has seen to it. */
    val stopsDownloads: Boolean get() = this is FolderGone || this is NoSpace
}

internal data class NeedFacts(
    val problem: FileProblem? = null,
    val missing: List<Long> = emptyList(),
    val hasStores: Boolean = true,
    /** The sources the stores have, empty until they were asked. */
    val listed: Set<Long> = emptySet(),
    /** The missing ones the user was shown no store has. */
    val seen: Set<Long> = emptySet(),
    val getting: Getting = Getting(),
    val updating: RunningUpdate? = null,
    val notRestored: Int = 0,
    val folderGone: Boolean = false,
    val noSpace: Boolean = false,
    val move: MoveState? = null,
    val oldMusic: OldMusicLine? = null,
    val loggedOut: Int = 0,
    val refreshing: RefreshRun? = null,
    val matching: LibraryRun? = null,
    val asksTracking: Boolean = false,
    /** The series a refresh is recommended for. */
    val unlinked: Int = 0,
)

/** What there is to do, the most pressing first. */
internal fun needs(facts: NeedFacts): List<Need> = buildList {
    facts.problem?.let { add(Need.BadFile(it)) }
    val getting = facts.getting
    val missing = facts.missing.filter { it in facts.listed || it !in facts.seen }
    when {
        getting.running -> add(
            Need.Getting(getting.arrived.size + getting.failed.size + getting.declined.size, getting.wanted.size),
        )

        missing.isEmpty() -> Unit

        !facts.hasStores -> add(Need.NoStore(missing))

        getting.refused -> add(Need.NotAllowed(missing))

        facts.listed.isEmpty() -> add(if (getting.unreachable) Need.Unreachable else Need.Missing(missing))

        else -> {
            val (listed, elsewhere) = missing.partition { it in facts.listed }
            val (failed, waiting) = listed.partition { it in getting.failed }
            if (waiting.isNotEmpty()) add(Need.Missing(waiting))
            if (failed.isNotEmpty()) add(Need.NotDownloaded(failed))
            if (elsewhere.isNotEmpty()) add(Need.Elsewhere(elsewhere))
        }
    }
    facts.updating?.let { add(Need.Updating(it.done, it.total)) }
    if (facts.notRestored > 0) add(Need.NotRestored(facts.notRestored))
    if (facts.folderGone) {
        add(Need.FolderGone)
    } else if (facts.noSpace) {
        add(Need.NoSpace)
    }
    when (facts.move) {
        null -> Unit
        is MoveState.Running -> add(Need.Moving(facts.move.share))
        is MoveState.Stuck -> add(Need.NotMoved(facts.move.space))
    }
    facts.oldMusic?.let { add(Need.OldMusic(it)) }
    if (facts.loggedOut > 0) add(Need.LoggedOut(facts.loggedOut))
    // What it finds goes through the library run, whose end is said after this one's
    facts.refreshing?.let {
        add(if (it.isOver) Need.Refreshed(it.found, it.total) else Need.Refreshing(it.done, it.total))
    }
    facts.matching?.let {
        add(if (it.isOver) Need.Matched(it.matched, it.total) else Need.Matching(it.done, it.total))
    }
    if (facts.asksTracking) {
        add(Need.Tracking)
    } else if (facts.unlinked > 0) {
        add(Need.Unlinked(facts.unlinked))
    }
}

/** What there is to do now ([needs]), worked out from the library and the settings. */
@Inject
@SingleIn(AppScope::class)
class Needs(
    preferenceStore: PreferenceStore,
    setup: Setup,
    restore: Restore,
    sources: MissingSources,
    stores: GetExtensionStores,
    storagePreferences: StoragePreferences,
    ownDownloads: OwnDownloads,
    trackers: TrackerManager,
    db: NeiroDb,
    oldMusic: OldMusic,
    updates: UpdateRuns,
    autoTracking: AutoTracking,
    trackingAnswers: TrackingAnswers,
    refresh: MetadataRefresh,
    queue: QueueSights,
) {
    private val seen = preferenceStore.getStringSet(Preference.appStateKey("neiro_sources_elsewhere"), emptySet())

    private val restoreFacts = combine(restore.problem, restore.failed.changes()) { problem, failed ->
        NeedFacts(problem = problem, notRestored = failed)
    }

    private val sourceFacts = combine(
        sources.missing.filterNotNull(),
        sources.getting,
        stores.subscribe().map { it.isNotEmpty() }.distinctUntilChanged(),
        sources.listed,
        seen.changes(),
    ) { missing, getting, hasStores, listed, seen ->
        NeedFacts(
            missing = missing,
            hasStores = hasStores,
            listed = listed,
            seen = seen.mapNotNullTo(HashSet()) { it.toLongOrNull() },
            getting = getting,
        )
    }

    /** Looked at again each time the app is opened. */
    private val storage = combine(
        storagePreferences.baseStorageDirectory.changes(),
        DownloadLocation.picks,
        ownDownloads.state,
        queue.lacksSpace,
    ) { _, _, move, noSpace -> NeedFacts(folderGone = DownloadLocation.isGone(), noSpace = noSpace, move = move) }

    private val loggedOut = combine(
        db.followed("manga_track").map {
            db.query(
                """
                SELECT DISTINCT t.tracker_id FROM manga_track t JOIN manga m ON m.id = t.manga_id
                WHERE m.user_favorite_at IS NOT NULL
                """,
            ) { getLong(0)!! }
        },
        trackers.loggedInTrackersFlow(),
        autoTracking.awaitsLogin,
    ) { used, loggedIn, awaited ->
        val out = used.filter { id ->
            val tracker = trackers.get(id)
            tracker != null && tracker !is EnhancedTracker && loggedIn.none { it.id == id }
        }
        (awaited + out).size
    }

    private val tracking = combine(
        autoTracking.libraryRun,
        trackingAnswers.open,
        refresh.news,
        // The others don't wait for the count
        refresh.recommended.onStart { emit(0) },
    ) { matching, questions, refreshing, unlinked ->
        NeedFacts(refreshing = refreshing, matching = matching, asksTracking = questions.isAny, unlinked = unlinked)
    }

    val current: StateFlow<List<Need>> =
        combine(
            restoreFacts,
            sourceFacts,
            storage,
            loggedOut,
            // One question at a time
            combine(
                oldMusic.line,
                setup.stage,
                updates.running,
                tracking,
            ) { line, stage, updating, tracking ->
                val isSetUp = stage == SetupStage.DONE
                (if (isSetUp) tracking else NeedFacts()).copy(oldMusic = line.takeIf { isSetUp }, updating = updating)
            },
        ) { restore, sources, storage, loggedOut, atWork ->
            needs(
                sources.copy(
                    problem = restore.problem,
                    notRestored = restore.notRestored,
                    folderGone = storage.folderGone,
                    noSpace = storage.noSpace,
                    move = storage.move,
                    oldMusic = atWork.oldMusic,
                    updating = atWork.updating,
                    refreshing = atWork.refreshing,
                    matching = atWork.matching,
                    asksTracking = atWork.asksTracking,
                    unlinked = atWork.unlinked,
                    loggedOut = loggedOut,
                ),
            )
        }.stateIn(
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            SharingStarted.WhileSubscribed(5_000),
            emptyList(),
        )

    /** The user saw that no store has [sources]. */
    fun elsewhereSeen(sources: List<Long>) {
        seen.set(seen.get() + sources.map(Long::toString))
    }
}
