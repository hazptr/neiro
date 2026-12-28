package neiro.track

import android.app.Application
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Links series to their entries on trackers without anyone waiting for it: what the user picked ([track]), series he
 * had tracked by the ids their source names ([trackByIds]), and, on the trackers he has the library tracked on
 * ([TrackingAnswers]), the started series of the library whose source names an id: all of them after his yes
 * ([LibraryRun]), later ones once read. An entry already on the user's list stays as it is ([ListEntry]). What he took
 * off isn't put back.
 */
@Inject
@SingleIn(AppScope::class)
class AutoTracking(
    private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val getManga: GetManga,
    private val getChapters: GetChaptersByMangaId,
    private val trackPreferences: TrackPreferences,
    private val seriesSettings: SeriesSettings,
    private val finder: TrackFinder,
    private val said: TrackingAnswers,
    private val matched: MatchedLinks,
    private val listEntry: ListEntry,
    preferenceStore: PreferenceStore,
) {
    /** The series still to be put on trackers by their ids. */
    private val waiting = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracking_waiting"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, InLine>>(it) },
    )

    /** The series it was tried for and that aren't linked, by id: the user may track them. */
    val failed = preferenceStore.getStringSet(Preference.appStateKey("neiro_auto_tracking_failed"), emptySet())

    /** What the user picked and isn't linked yet, by series id. */
    private val picked = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracking_picked"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, List<Pick>>>(it) },
    )

    private val library = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracking_library"),
        defaultValue = LibraryRun(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<LibraryRun>(it) },
    )

    /** How often in a row nothing could be linked. */
    private val vain = preferenceStore.getInt(Preference.appStateKey("neiro_tracking_vain"), 0)

    private val mutableAdded = MutableSharedFlow<Long>(extraBufferCapacity = 8)

    /** The series being added to the library, one by one. */
    val added: SharedFlow<Long> = mutableAdded.asSharedFlow()

    // One that was replaced still finishes the entry it's at
    private val running = Mutex()

    /** Held while a link is made or taken away. */
    private val linking = Mutex()

    private val fills = MutableStateFlow<Map<Long, Fill>>(emptyMap())

    /** What was linked since for the series whose pages are open. */
    private val made = MutableStateFlow<Map<Long, List<Made>>>(emptyMap())

    // The library

    /**
     * How many started series of the library would go on [trackers], or more of them, with the other answer as it is.
     */
    suspend fun countLibrary(trackers: Collection<Long>): Int = finder.library(trackers.toSet()).size

    /** The answer to whether the library is tracked on [trackers]. With yes the series in it follow. */
    fun trackLibrary(trackers: Collection<Long>, isTracked: Boolean) {
        said.setLibrary(trackers, isTracked)
        if (isTracked) appScope.launch { lineUpLibrary() }
    }

    /** The answer to whether MangaBaka may be asked. With yes the series follow that wait for nothing else. */
    fun matchWithMangaBaka(isUsed: Boolean) {
        said.setMangaBaka(isUsed)
        if (isUsed) appScope.launch { lineUpLibrary() }
    }

    internal suspend fun lineUpLibrary() {
        val series = finder.library(said.trackedOn())
        synchronized(waiting) {
            val now = waiting.get()
            val new = series.filter { now[it.manga.id]?.isCounted != true }
            if (new.isEmpty()) return
            waiting.set(
                now + new.associate {
                    val line = InLine(expected = namedOf(it.manga, it.trackers), isCounted = it.isAsked)
                    it.manga.id to line.with(now[it.manga.id])
                },
            )
            val asked = new.count { it.isAsked }
            val run = library.get().takeUnless { it.isOver } ?: LibraryRun()
            if (asked > 0) library.set(run.copy(total = run.total + asked))
        }
        AutoTrackingWorker.start(context)
    }

    /**
     * How far MangaBaka is with the library, null when there is nothing to say: no run that needs it, or one that waits
     * for a connection. Once over it stays until [forgetLibraryRun].
     */
    val libraryRun: Flow<LibraryRun?> by lazy {
        val isRunning = AutoTrackingWorker.isRunning(context).distinctUntilChanged().withIndex()
            .transformLatest { (at, isRunning) ->
                // It starts anew whenever something is added
                if (!isRunning && at > 0) delay(BETWEEN_WORKS)
                emit(isRunning)
            }
        combine(library.changes(), isRunning) { run, isRunning ->
            run.takeIf { it.total > 0 && (it.isOver || isRunning) }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    /** The end of the run was seen. */
    fun forgetLibraryRun() = synchronized(waiting) { if (library.get().isOver) library.delete() }

    // What brings a series in line

    /** The series [mangaId] was added to the library. */
    fun onAdded(mangaId: Long) {
        appScope.launch {
            mutableAdded.emit(mangaId)
            consider(mangaId)
        }
    }

    /** A chapter of the series [mangaId] was read, outside incognito mode. */
    fun onRead(mangaId: Long) {
        if (trackPreferences.autoUpdateTrack.get()) appScope.launch { consider(mangaId) }
    }

    /** Chapters of the series [mangaIds] were marked as read. */
    fun onMarkedRead(mangaIds: Set<Long>) {
        if (trackPreferences.autoUpdateTrackOnMarkRead.get() != AutoTrackState.ALWAYS) return
        appScope.launch { mangaIds.forEach { consider(it) } }
    }

    /** The user unlinked the series [mangaId] from a tracker. Off the last one, it isn't tracked by itself any more. */
    fun onUnlinked(mangaId: Long, trackerId: Long) {
        appScope.launch {
            val manga = getManga.await(mangaId) ?: return@launch
            matched.remove(manga, setOf(trackerId))
            if (finder.links(manga).any { it.trackerId != trackerId }) {
                finder.leaveOut(manga, setOf(trackerId))
            } else {
                finder.leaveOutEverywhere(manga)
            }
        }
    }

    /** [current] was migrated to [target]. */
    fun onMigrated(current: Manga, target: Manga) {
        finder.onMigrated(current, target)
        matched.onMigrated(current, target)
        seriesSettings.get(SeriesKey.of(current), SeriesSettings.TRACKING_ASKED)?.let {
            seriesSettings.set(SeriesKey.of(target), SeriesSettings.TRACKING_ASKED, it)
        }
    }

    /** What was picked for the series [mangaId], until it is linked. */
    fun picks(mangaId: Long): Flow<List<Pick>> = picked.changes().map { it[mangaId].orEmpty() }.distinctUntilChanged()

    /** What the series [mangaId] is about to be linked to: what was picked, and the entries its source names. */
    fun pending(mangaId: Long): Flow<List<Pick>> = combine(picks(mangaId), inLine(mangaId)) { picks, line ->
        val open = picks.filterNot { it.hasFailed }
        open + line?.expected.orEmpty().filter { id -> open.none { it.trackerId == id } }.map { Pick(it, "") }
    }.distinctUntilChanged()

    internal suspend fun pendingNow(mangaId: Long): List<Pick> = pending(mangaId).first()

    /** Whether the series [mangaId] is being put on trackers by its ids. */
    fun isInLine(mangaId: Long): Flow<Boolean> = inLine(mangaId).map { it != null }.distinctUntilChanged()

    private fun inLine(mangaId: Long): Flow<InLine?> = waiting.changes().map { it[mangaId] }.distinctUntilChanged()

    /** What the catalog is asked for the series [mangaId], or was last while its page is open. */
    fun fill(mangaId: Long): Flow<Fill?> = fills.map { it[mangaId] }.distinctUntilChanged()

    /** Links the series [mangaId] to [picks], as soon as there is a connection. */
    fun track(mangaId: Long, picks: List<Pick>) {
        change(mangaId) { all -> all.filter { old -> picks.none { it.trackerId == old.trackerId } } + picks }
        AutoTrackingWorker.start(context)
    }

    /**
     * The user had [manga] tracked wherever its ids lead, its source's and those of what he linked. With [isEverywhere]
     * also where he took it off before.
     */
    suspend fun trackByIds(manga: Manga, isEverywhere: Boolean = true) {
        if (isEverywhere) finder.letIn(manga)
        val expected = namedOf(manga, finder.missing(manga, isByHand = true))
        lineUp(manga.id, InLine(expected, isByHand = true))
    }

    /** The user was told what of the series [mangaId] didn't get linked. */
    fun forgetFailed(mangaId: Long) = change(mangaId) { all -> all.filterNot { it.hasFailed } }

    private fun change(mangaId: Long, to: (List<Pick>) -> List<Pick>) = synchronized(picked) {
        val all = picked.get()
        val now = to(all[mangaId].orEmpty())
        picked.set(if (now.isEmpty()) all - mangaId else all + (mangaId to now))
    }

    /** Puts the series [mangaId] in line if there is a tracker it is to be on and isn't yet. */
    internal suspend fun consider(mangaId: Long) {
        val manga = getManga.await(mangaId) ?: return
        val missing = missing(manga)
        if (missing.isEmpty() || finder.isIncognito(manga)) return
        lineUp(mangaId, InLine(namedOf(manga, missing)))
    }

    private fun lineUp(mangaId: Long, line: InLine) {
        synchronized(waiting) {
            val all = waiting.get()
            waiting.set(all + (mangaId to line.with(all[mangaId])))
        }
        AutoTrackingWorker.start(context)
    }

    /** Those of [trackers] that the source of [manga] names an entry on. */
    private fun namedOf(manga: Manga, trackers: Map<MangaTracker, Tracker>): List<Long> {
        val named = finder.named(manga).keys
        return trackers.filterKeys { it in named }.map { it.value.id }
    }

    /** The trackers [manga] is to be put on by itself. */
    private suspend fun missing(manga: Manga): Map<MangaTracker, Tracker> {
        if (said.trackedOn().isEmpty() || getChapters.await(manga.id).none { it.read }) return emptyMap()
        return finder.missing(manga)
    }

    // The work

    enum class Outcome {
        DONE,

        /** Some of it has to be tried again. */
        LATER,

        /** It goes on, but took as long as it may at a time. */
        MORE,

        /** It was tried in vain too often. */
        FAILED,
    }

    /** Goes through what was picked and the series in line: first what the user is waiting for, the library last. */
    suspend fun run(longest: Duration = LONGEST): Outcome = running.withLock {
        val began = TimeSource.Monotonic.markNow()
        val tried = HashSet<Any>()
        var hasLinked = false
        try {
            while (true) {
                for ((id, picks) in picked.get()) {
                    for (pick in picks) {
                        if (pick.hasFailed || !tried.add(id to pick)) continue
                        if (link(id, pick)) hasLinked = true
                    }
                }
                val open = picked.get().filterValues { picks -> picks.any { !it.hasFailed } }.keys
                val (id, line) = waiting.get().entries.filter { it.key !in tried && it.key !in open }
                    .minByOrNull { (_, line) -> line.turn } ?: break
                if (began.elapsedNow() > longest) return@withLock Outcome.MORE
                tried += id
                if (goOn(id, line)) hasLinked = true
            }
        } catch (e: HttpException) {
            // Too many requests: whatever is left would only add to them
            logcat(LogPriority.WARN, e) { "Tracking put off" }
        }
        val isDone = waiting.get().isEmpty() && picked.get().values.flatten().all { it.hasFailed }
        vain.set(if (isDone || hasLinked || !context.isOnline()) 0 else vain.get() + 1)
        when {
            isDone -> Outcome.DONE
            vain.get() < TRIES -> Outcome.LATER
            else -> {
                giveUp()
                Outcome.FAILED
            }
        }
    }

    /** What still isn't linked waits for the next chapter read; what was picked won't be tried again. */
    private fun giveUp() {
        vain.set(0)
        picked.get().keys.forEach { id -> change(id) { all -> all.map { it.copy(hasFailed = true) } } }
        synchronized(waiting) {
            val left = waiting.get()
            failed.set(failed.get() + left.keys.map { "$it" })
            count(left.values.count { it.isCounted })
            waiting.set(left.mapValues { it.value.copy(isCounted = false) })
        }
    }

    /** [of] so many series MangaBaka is through, and it matched so many of them. */
    private fun count(of: Int, matched: Int = 0) {
        val run = library.get()
        if (of > 0 && run.total > 0) library.set(run.copy(done = run.done + of, matched = run.matched + matched))
    }

    /** Returns whether the series [mangaId] is done with. */
    private suspend fun goOn(mangaId: Long, line: InLine): Boolean {
        val manga = getManga.await(mangaId)
        try {
            if (manga != null && !track(manga, line.isByHand)) return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpException && e.code == TOO_MANY_REQUESTS) throw e
            logcat(LogPriority.WARN, e) { "Tracking a series put off" }
            return false
        }
        val links = manga?.let { finder.links(it) }.orEmpty()
        val isMatched = manga != null && matched.among(manga, links).isNotEmpty()
        val hasFailed = manga != null && !finder.isTracked(manga)
        failed.set(if (hasFailed) failed.get() + "$mangaId" else failed.get() - "$mangaId")
        leaveLine(mangaId, isMatched)
        return true
    }

    private fun leaveLine(mangaId: Long, isMatched: Boolean = false) = synchronized(waiting) {
        val all = waiting.get()
        val line = all[mangaId] ?: return@synchronized
        waiting.set(all - mangaId)
        if (line.isCounted) count(of = 1, matched = if (isMatched) 1 else 0)
    }

    /** Returns false when a tracker has to be tried again. */
    private suspend fun track(manga: Manga, isByHand: Boolean): Boolean {
        val missing = if (isByHand) finder.missing(manga, isByHand = true) else missing(manga)
        val named = finder.named(manga)
        val isWanted = { manga.id in waiting.get() }
        var isDone = true
        // These need nobody else
        for ((site, tracker) in missing) {
            val id = named[site] ?: continue
            if (link(tracker, Pick(tracker.id, id), manga.id, isWanted) == null) isDone = false
        }
        val others = missing.filterKeys { it !in named }
        if (others.isEmpty()) return isDone
        fills.update { it + (manga.id to Fill(isAsking = true, others.values.map { it.id })) }
        var end: Fill? = null
        try {
            val ids = finder.ids(manga, others.keys, byLinked = isByHand)
            val linked = others.filter { (site, tracker) ->
                val id = ids[site] ?: return@filter false
                val isLinked = link(tracker, Pick(tracker.id, id, isMatched = true), manga.id, isWanted)
                if (isLinked == null) isDone = false
                isLinked == true
            }
            if (isDone) end = Fill(isAsking = false, others.values.map { it.id }, linked.values.map { it.id })
        } finally {
            // What came of it matters only to an open page
            val said = end?.takeIf { isWanted() && manga.id in made.value }
            fills.update { if (said != null) it + (manga.id to said) else it - manga.id }
        }
        return isDone
    }

    private suspend fun link(mangaId: Long, pick: Pick): Boolean {
        val tracker = finder.loggedIn(pick.trackerId)
        val isLinked = if (tracker == null || getManga.await(mangaId) == null) {
            // Nothing to link any more
            true
        } else {
            link(tracker, pick, mangaId) { pick in picked.get()[mangaId].orEmpty() } ?: return false
        }
        change(mangaId) { all ->
            if (isLinked) all - pick else all.map { if (it == pick) it.copy(hasFailed = true) else it }
        }
        return true
    }

    /**
     * Whether [tracker] has the entry of [pick] and it still [isWanted]: it is linked then. Null when it has to be
     * tried again.
     */
    private suspend fun link(tracker: Tracker, pick: Pick, mangaId: Long, isWanted: () -> Boolean): Boolean? = try {
        val entry = finder.entry(tracker, pick.id)
        entry?.private = pick.isPrivate
        entry != null && linking.withLock {
            if (!isWanted()) return@withLock false
            withContext(NonCancellable) {
                val isNew = listEntry.link(tracker, entry, mangaId, pick.isChange) ?: return@withContext
                if (pick.isMatched) getManga.await(mangaId)?.let { matched.add(it, tracker.id, entry.remote_id) }
                // Taking back a change would leave neither
                if (pick.isChange) return@withContext
                made.update { all ->
                    val before = all[mangaId] ?: return@update all
                    all + (mangaId to before + Made(tracker.id, isNew))
                }
            }
            true
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Mihon's trackers throw errors too, for a status they don't know
        logcat(LogPriority.WARN, e) { "${tracker.name}: linking failed" }
        if (e is HttpException && e.code == TOO_MANY_REQUESTS) throw e
        false.takeIf { e is HttpException && e.code == NOT_FOUND }
    }

    // Taking it back

    /** What is linked for the series [mangaId] from now on can be undone, until [close]. */
    fun open(mangaId: Long) = made.update { it + (mangaId to emptyList()) }

    fun close(mangaId: Long) {
        made.update { it - mangaId }
        fills.update { all -> if (all[mangaId]?.isAsking == false) all - mangaId else all }
    }

    /** Whether something was linked for the series [mangaId] since its page is open, or is about to be. */
    fun canUndo(mangaId: Long): Flow<Boolean> =
        combine(made, pending(mangaId)) { made, pending ->
            made[mangaId].orEmpty().isNotEmpty() || pending.isNotEmpty()
        }.distinctUntilChanged()

    /**
     * Takes back what was linked for [manga] since its page is open, and what is about to be: entries that are new on
     * the user's lists go from there too. It isn't tracked there by itself again.
     */
    suspend fun undo(manga: Manga) {
        val pending = pendingNow(manga.id).map { it.trackerId }
        withoutLinking(manga.id) {
            val undone = made.value[manga.id].orEmpty()
            val (gone, left) = finder.links(manga).partition { link -> undone.any { it.trackerId == link.trackerId } }
            val new = undone.filter { it.isNew }.map { it.trackerId }
            if (left.isEmpty()) {
                finder.leaveOutEverywhere(manga)
            } else {
                finder.leaveOut(manga, (gone.map { it.trackerId } + pending).toSet())
            }
            val _ = unlink(manga, gone) { it.trackerId in new }
            made.update { if (manga.id in it) it + (manga.id to emptyList()) else it }
        }
    }

    /**
     * Takes [manga] off all trackers, with [isOffLists] also off the user's lists there, for good. Returns the trackers
     * whose lists it is still on, by their ids: no answer, or they can't do that.
     */
    suspend fun stop(manga: Manga, isOffLists: Boolean): List<Long> = withoutLinking(manga.id) {
        finder.leaveOutEverywhere(manga)
        unlink(manga, finder.links(manga)) { isOffLists }
    }

    /** Unlinks [manga] from the trackers with [ids] and leaves the user's lists as they are. */
    internal suspend fun unlink(manga: Manga, ids: Set<Long>) = linking.withLock {
        val _ = unlink(manga, finder.links(manga).filter { it.trackerId in ids }) { false }
    }

    /** Runs [block] with nothing of the series [mangaId] on its way to a tracker. */
    private suspend fun <T> withoutLinking(mangaId: Long, block: suspend () -> T): T {
        change(mangaId) { emptyList() }
        leaveLine(mangaId)
        fills.update { it - mangaId }
        return linking.withLock { withContext(NonCancellable) { block() } }
    }

    private suspend fun unlink(manga: Manga, links: List<Track>, isDeleted: (Track) -> Boolean): List<Long> {
        val left = links.filter { link ->
            finder.unlink(manga, link.trackerId)
            isDeleted(link) && !delete(link)
        }
        matched.remove(manga, links.mapTo(HashSet()) { it.trackerId })
        return left.map { it.trackerId }
    }

    private suspend fun delete(link: Track): Boolean = try {
        val tracker = finder.loggedIn(link.trackerId) as? DeletableTracker
        tracker?.delete(link)
        tracker != null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        logcat(LogPriority.WARN, e) { "${finder.nameOf(link.trackerId)}: not taken off the list" }
        false
    }

    /**
     * The entry with [id] on a tracker, and how it was [listed] when the user picked it; null for a new one, which is
     * put there [isPrivate]. [isChange]: the series is on another one there. [isMatched]: MangaBaka gave the id.
     */
    @Serializable
    data class Pick(
        val trackerId: Long,
        val id: String,
        val listed: Listed? = null,
        val hasFailed: Boolean = false,
        val isPrivate: Boolean = false,
        val isChange: Boolean = false,
        val isMatched: Boolean = false,
    )

    /**
     * A series in line: [expected] are the trackers its source names an entry on, by their ids, [isByHand] that the
     * user had it tracked, [isCounted] that it is one of a [LibraryRun].
     */
    @Serializable
    private data class InLine(
        val expected: List<Long>,
        val isByHand: Boolean = false,
        val isCounted: Boolean = false,
    ) {
        val turn: Int
            get() = when {
                isByHand -> 0
                isCounted -> 2
                else -> 1
            }

        fun with(old: InLine?) = copy(
            isByHand = isByHand || old?.isByHand == true,
            isCounted = isCounted || old?.isCounted == true,
        )
    }

    /**
     * What the catalog is asked for: the entries of a series on [trackerIds], of which it had those on [added] once it
     * no longer [isAsking].
     */
    data class Fill(val isAsking: Boolean, val trackerIds: List<Long>, val added: List<Long> = emptyList())

    /** A link, and whether its entry [isNew] on the user's list. */
    private class Made(val trackerId: Long, val isNew: Boolean)

    companion object {
        private const val NOT_FOUND = 404
        private const val TOO_MANY_REQUESTS = 429
        private const val TRIES = 5

        /** Android stops work after ten minutes. */
        private val LONGEST = 8.minutes
        private val BETWEEN_WORKS = 2.seconds

        val instance: AutoTracking by lazy { Injekt.get<Application>().metroGraph<AutoTrackingGraph>().autoTracking }
    }
}

/** How far MangaBaka is with the series of the library it is asked about: [done] of [total], and [matched] so many. */
@Serializable
data class LibraryRun(val total: Int = 0, val done: Int = 0, val matched: Int = 0) {
    val isOver: Boolean get() = done >= total
}

@ContributesTo(AppScope::class)
interface AutoTrackingGraph {
    val autoTracking: AutoTracking
    val askTracking: AskTracking
    val trackingAnswers: TrackingAnswers
    val matchedLinks: MatchedLinks
    val seriesTrackings: SeriesTrackings
}
