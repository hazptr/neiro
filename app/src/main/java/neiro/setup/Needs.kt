package neiro.setup

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import neiro.downloads.DownloadLocation
import neiro.downloads.FolderRequest
import neiro.downloads.MoveState
import neiro.downloads.OwnDownloads
import neiro.downloads.QueueSights
import neiro.oldmusic.OldMusic
import neiro.oldmusic.OldMusicLine
import neiro.track.LibraryScan
import neiro.track.Logins
import neiro.track.ScanNews
import neiro.track.TrackingAnswers
import neiro.track.Untracked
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
    data class Missing(val sources: List<Long>, override val isPutOff: Boolean = false) : Need
    data class NotDownloaded(val sources: List<Long>) : Need
    data class NoStore(val sources: List<Long>, override val isPutOff: Boolean = false) : Need
    data class Elsewhere(val sources: List<Long>, override val isPutOff: Boolean = false) : Need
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

    /** [trackers] aren't empty. */
    data class LoggedOut(val trackers: List<Logins.Lost>) : Need {
        override val isPutOff: Boolean get() = trackers.all { it.isPutOff }
    }

    /** The library is scanned for series to track, or was: what came of it goes by itself. */
    data class Scan(val news: ScanNews) : Need

    /** The user is logged in to a tracker and wasn't asked about it. */
    data object Tracking : Need

    /** A scan may find [count] series on the trackers. */
    data class Unlinked(val count: Int) : Need

    /** He said not now to all it is about: it is only said where he looks for it. */
    val isPutOff: Boolean get() = false

    /** It is under way, or answers what the user just did: said wherever they are. */
    val isNow: Boolean get() = this is Getting || this is BadFile ||
        this is Updating || this is Moving || (this is OldMusic && line.isNow) || this is Scan

    val isAboutSources: Boolean
        get() = when (this) {
            is Getting, Unreachable, is NotAllowed, is Missing, is NotDownloaded, is NoStore, is Elsewhere -> true

            is BadFile, is Updating, is NotRestored, FolderGone, NoSpace, is Moving, is NotMoved,
            is OldMusic, is LoggedOut, is Scan, Tracking, is Unlinked,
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
    val listed: Listed = Listed(),
    /** The missing ones the user was shown no store has. */
    val seen: Set<Long> = emptySet(),
    /** The ones he said not now to. */
    val putOff: Set<Long> = emptySet(),
    val getting: Getting = Getting(),
    val updating: RunningUpdate? = null,
    val notRestored: Int = 0,
    val folderGone: Boolean = false,
    val noSpace: Boolean = false,
    val move: MoveState? = null,
    val oldMusic: OldMusicLine? = null,
    val loggedOut: List<Logins.Lost> = emptyList(),
    val scan: ScanNews? = null,
    val asksTracking: Boolean = false,
    /** The series a scan is recommended for. */
    val unlinked: Int = 0,
)

/** What there is to do, the most pressing first. */
internal fun needs(facts: NeedFacts): List<Need> = buildList {
    facts.problem?.let { add(Need.BadFile(it)) }
    if (facts.getting.running) {
        val (_, wanted, arrived, failed, declined) = facts.getting
        add(Need.Getting(arrived.size + failed.size + declined.size, wanted.size))
    }
    facts.updating?.let { add(Need.Updating(it.done, it.total)) }
    (facts.move as? MoveState.Running)?.let { add(Need.Moving(it.share)) }
    addAll(sourceNeeds(facts))
    if (facts.notRestored > 0) add(Need.NotRestored(facts.notRestored))
    if (facts.folderGone) {
        add(Need.FolderGone)
    } else if (facts.noSpace) {
        add(Need.NoSpace)
    }
    (facts.move as? MoveState.Stuck)?.let { add(Need.NotMoved(it.space)) }
    facts.oldMusic?.let { add(Need.OldMusic(it)) }
    if (facts.loggedOut.isNotEmpty()) add(Need.LoggedOut(facts.loggedOut))
    facts.scan?.let { add(Need.Scan(it)) }
    if (facts.asksTracking) {
        add(Need.Tracking)
    } else if (facts.unlinked > 0) {
        add(Need.Unlinked(facts.unlinked))
    }
}

/** What there is to do about the sources that aren't here, unless they are being got. */
private fun sourceNeeds(facts: NeedFacts): List<Need> {
    val getting = facts.getting
    val missing = facts.missing.filter { it in facts.listed.sources || it !in facts.seen }
    val isPutOff = { sources: List<Long> -> facts.putOff.containsAll(sources) }
    return when {
        getting.running || missing.isEmpty() -> emptyList()

        !facts.hasStores -> listOf(Need.NoStore(missing, isPutOff(missing)))

        getting.refused -> listOf(Need.NotAllowed(missing))

        else -> {
            val (listed, others) = missing.partition { it in facts.listed.sources }
            val elsewhere = if (facts.listed.isAll) others else emptyList()
            // A store that wasn't asked yet, or didn't answer, may have them
            val unclear = others - elsewhere.toSet()
            val isUnreachable = getting.unreachable && unclear.isNotEmpty()
            val failed = listed.filter { it in getting.failed }
            val waiting = (if (isUnreachable) listed else missing - elsewhere.toSet()) - failed.toSet()
            buildList {
                if (isUnreachable) add(Need.Unreachable)
                if (waiting.isNotEmpty()) add(Need.Missing(waiting, isPutOff(waiting)))
                if (failed.isNotEmpty()) add(Need.NotDownloaded(failed))
                if (elsewhere.isNotEmpty()) add(Need.Elsewhere(elsewhere, isPutOff(elsewhere)))
            }
        }
    }
}

/** What there is to do now ([needs]), worked out from the library and the settings. */
@Inject
@SingleIn(AppScope::class)
class Needs(
    preferenceStore: PreferenceStore,
    setup: Setup,
    restore: Restore,
    private val sources: MissingSources,
    storagePreferences: StoragePreferences,
    private val ownDownloads: OwnDownloads,
    location: DownloadLocation,
    private val folderRequest: FolderRequest,
    oldMusic: OldMusic,
    updates: UpdateRuns,
    logins: Logins,
    trackingAnswers: TrackingAnswers,
    scan: LibraryScan,
    untracked: Untracked,
    queue: QueueSights,
) {
    private val seen = preferenceStore.getStringSet(Preference.appStateKey("neiro_sources_elsewhere"), emptySet())

    private val putOff = preferenceStore.getStringSet(Preference.appStateKey("neiro_sources_put_off"), emptySet())

    private val restoreFacts = combine(restore.problem, restore.failed.changes()) { problem, failed ->
        NeedFacts(problem = problem, notRestored = failed)
    }

    private val sourceFacts = combine(
        sources.missing.filterNotNull(),
        sources.getting,
        sources.hasStores,
        sources.listed,
        combine(seen.changes(), putOff.changes()) { seen, putOff -> ids(seen) to ids(putOff) },
    ) { missing, getting, hasStores, listed, (seen, putOff) ->
        NeedFacts(
            missing = missing,
            hasStores = hasStores,
            listed = listed,
            seen = seen,
            putOff = putOff,
            getting = getting,
        )
    }

    /** Looked at again each time the app is opened. */
    private val storage = combine(
        storagePreferences.baseStorageDirectory.changes(),
        location.picks,
        ownDownloads.state,
        queue.lacksSpace,
    ) { _, _, move, noSpace -> NeedFacts(folderGone = location.isGone(), noSpace = noSpace, move = move) }

    private val tracking = combine(
        scan.news,
        trackingAnswers.open,
        // The others don't wait for the count
        untracked.recommended.onStart { emit(0) },
    ) { news, questions, unlinked ->
        NeedFacts(scan = news, asksTracking = questions.isAny, unlinked = unlinked)
    }

    val current: StateFlow<List<Need>> =
        combine(
            restoreFacts,
            sourceFacts,
            storage,
            logins.lost,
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
        ) { restore, sources, storage, lost, atWork ->
            needs(
                sources.copy(
                    problem = restore.problem,
                    notRestored = restore.notRestored,
                    folderGone = storage.folderGone,
                    noSpace = storage.noSpace,
                    move = storage.move,
                    oldMusic = atWork.oldMusic,
                    updating = atWork.updating,
                    scan = atWork.scan,
                    asksTracking = atWork.asksTracking,
                    unlinked = atWork.unlinked,
                    loggedOut = lost,
                ),
            )
        }.stateIn(
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            SharingStarted.WhileSubscribed(5_000),
            emptyList(),
        )

    /** The folder picked is gone: another, or the same again. */
    fun pickFolder() = folderRequest.choose()

    /** Tries the move of the downloads again. */
    fun moveAgain() = ownDownloads.start()

    /** The downloads stay in the app. */
    fun cancelMove() = ownDownloads.cancel()

    /** The user saw that no store has [sources]. */
    fun elsewhereSeen(sources: List<Long>) {
        seen.set(seen.get() + sources.map(Long::toString))
    }

    /** Those missing now are only said in Browse from here on, and on their series. */
    fun sourcesNotNow() {
        sources.missing.value?.let { missing -> putOff.set(putOff.get() + missing.map(Long::toString)) }
        sources.forgetFailure()
    }

    private fun ids(stored: Set<String>): Set<Long> = stored.mapNotNullTo(HashSet()) { it.toLongOrNull() }
}
