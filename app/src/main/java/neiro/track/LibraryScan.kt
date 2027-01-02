package neiro.track

import android.content.Context
import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.category.CategoryParents
import neiro.details.sourceTitle
import neiro.library.LibraryViewUpdate
import neiro.network.networkChanges
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

/** How the scan of the library stands. */
@Immutable
sealed interface ScanState {

    /** There was none yet, or it was stopped before anything came of it. */
    data object None : ScanState

    /** [waitsFor]: it stands still for that. */
    data class Running(val done: Int, val total: Int, val waitsFor: Wait? = null) : ScanState

    /** What came of it, and still holds: so many series are [tracked], [ready] to be, or have a match [toCheck]. */
    data class Over(val tracked: Int, val ready: Int, val toCheck: Int) : ScanState

    sealed interface Wait {
        data object Connection : Wait

        /** MangaBaka or a tracker, by its [name]. */
        data class Site(val name: String) : Wait
    }
}

/** What the line over the tabs says of a scan: its [state], and the [cover] of the series it tracked last. */
@Immutable
data class ScanNews(val state: ScanState, val cover: MangaCover?)

/**
 * Looks for all started series of the library that can be tracked and aren't: has their sources name the ids they
 * weren't asked for ([ScanSources]), follows the ids ([AutoTracking.follow]), and has MangaBaka look for the others by
 * title. Where the library is tracked a series with an id is tracked at once; else it is ready to be, and one found by
 * title is for the user to check. What came of each is in [ScanStore], where a scan also goes on after the app was closed.
 *
 * What he picks to be looked through himself ([open]) is only ever ready, wherever the library is tracked, and has those in
 * it that aren't started. There is one scan at a time: whatever is asked for while one runs joins that.
 */
@Inject
@SingleIn(AppScope::class)
class LibraryScan(
    private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val getManga: GetManga,
    private val said: TrackingAnswers,
    private val finder: TrackFinder,
    private val sources: ScanSources,
    private val titles: TitleLookup,
    private val auto: AutoTracking,
    private val store: ScanStore,
    private val choices: ReadyChoices,
    private val untracked: Untracked,
    private val parents: CategoryParents,
    preferenceStore: PreferenceStore,
) {
    private val kept = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_library_scan"),
            defaultValue = Scan(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<Scan>(it) },
        ),
    )

    /** Held while a scan is begun or stopped. */
    private val beginning = Mutex()

    // One that was replaced still finishes the series it's at
    private val running = Mutex()

    /** The series that is being put on trackers. */
    private val turn = MutableStateFlow<Turn?>(null)

    init {
        // Its work may never have been asked for, or have broken off
        appScope.launch { if (store.hasOpen()) ScanWorker.goOn(context) }
        appScope.launch { auto.renewed.collect { begin(isAsked = false, isRenewed = true) } }
    }

    // What the app shows

    private val progress: Flow<ScanState> =
        combine(store.changes(), kept.changes(), finder.hides, auto.allPicks) { _, _, _, picks -> picks }
            .conflate().map { read(it) }.distinctUntilChanged()

    private suspend fun read(picks: Map<Long, List<AutoTracking.Pick>>): ScanState {
        val all = store.standing(kept.get().since)
        val done = all.count { it.result != null }
        if (done < all.size) return ScanState.Running(done, all.size)
        if (kept.get().since == 0L) return ScanState.None
        val shown = finder.shown(all, { it.mangaId }, { it.sourceId })
        return ScanState.Over(
            tracked = shown.count { it.isTracked || picks[it.mangaId].orEmpty().any { pick -> pick.isComing } },
            ready = shown.count { it.isReady },
            toCheck = shown.count { it.result == ScanResult.CHECK && !isAnswered(picks[it.mangaId]) },
        )
    }

    /** Says what it waits for once it stood still for a while, and at once where it is known when somebody looks. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: Flow<ScanState> = progress.withIndex().transformLatest { (at, now) ->
        if (now !is ScanState.Running) return@transformLatest emit(now)
        if (at > 0 || waitsFor() == null) {
            emit(now)
            delay(STILL)
        }
        val changes = context.networkChanges().onStart { emit(Unit) }
        emitAll(
            changes.transformLatest {
                while (true) {
                    emit(now.copy(waitsFor = waitsFor()))
                    delay(STILL)
                }
            },
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun waitsFor(): ScanState.Wait? {
        if (!context.isOnline()) return ScanState.Wait.Connection
        val site = kept.get().waitsFor ?: MANGABAKA.takeIf { finder.catalogRestsFor.isPositive() }
        return site?.let(ScanState.Wait::Site)
    }

    /** What to say of it wherever the user is: null once he saw how it ended ([seen]). */
    val news: Flow<ScanNews?> = combine(state, kept.changes(), finder.hides) { state, scan, _ ->
        val isNews = state is ScanState.Running || (state is ScanState.Over && !scan.isSeen)
        if (!isNews) return@combine null
        ScanNews(state, finder.shown(store.lastTracked(scan.since), { it.mangaId }, { it.sourceId }).firstOrNull())
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** The user saw how it ended. */
    fun seen() = change { it.copy(isSeen = true) }

    /** All there is to show of the last scan, and of what was tracked by itself. */
    val results: Flow<ScanResults> =
        combine(store.changes(), turn, finder.hides, auto.allPicks) { _, turn, _, picks -> turn to picks }
            .conflate().map { (turn, picks) -> results(turn, picks) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Whether what the user [picked] for a series leaves nothing to check. One refused on its own page is told there. */
    private fun isAnswered(picked: List<AutoTracking.Pick>?): Boolean = picked.orEmpty().any {
        it.isKept ||
            !it.hasFailed
    }

    /** He had it tracked from a list of the page, and it only waits for its turn. */
    private val AutoTracking.Pick.isComing: Boolean get() = isKept && !hasFailed

    /** The [picks] are read before the links they become: a series is in one of them at any time. */
    private suspend fun results(turn: Turn?, picks: Map<Long, List<AutoTracking.Pick>>): ScanResults {
        // First, so that what the last series came to is in those of a scan that is over
        val isOpen = store.hasOpen()
        val all = store.results(now())
        // Hundreds may have been picked at once
        val series = store.series(
            picks.filterValues { own ->
                own.any { it.isKept }
            }.keys + listOfNotNull(turn?.mangaId),
        )
        val under = turn?.let { series[it.mangaId] }?.let { series ->
            val on = all.tracked.find { it.series.id == series.id }?.trackers.orEmpty()
            val trackers = turn.trackers.associateWith { OnTracker.READY } + on
            ScanResults.Tracked(series, trackers, Instant.fromEpochMilliseconds(turn.since), isTracking = true)
        }
        val picked = picks.mapNotNull { (id, all) ->
            val kept = all.filter { it.isKept }.ifEmpty { return@mapNotNull null }
            // One that failed may be linked by himself since
            val left = if (kept.any { it.hasFailed }) {
                val linked = getManga.await(id)?.let { finder.links(it) }.orEmpty().map { it.trackerId }
                kept.filterNot { it.hasFailed && it.trackerId in linked }.ifEmpty { return@mapNotNull null }
            } else {
                kept
            }
            series[id]?.let { ScanResults.Picked(it, left) }
        }
        val taken = picked.associate { (series, own) -> series.id to own.map { it.trackerId } }
        val ready = all.ready.map { it.copy(trackerIds = it.trackerIds - taken[it.series.id].orEmpty().toSet()) }
            .filter { it.trackerIds.isNotEmpty() }
        val tracked = listOfNotNull(under) + all.tracked.filter { it.series.id != under?.series?.id }
        return ScanResults(
            tracked = shown(tracked) { it.series },
            ready = shown(ready) { it.series },
            toCheck = shown(all.toCheck.filterNot { isAnswered(picks[it.series.id]) }) { it.series },
            notTracked = shown(all.notTracked) { it.series },
            picked = shown(picked) { it.series },
            doors = all.doors,
            isOpen = isOpen,
        )
    }

    private suspend fun <T> shown(rows: List<T>, series: (T) -> ScannedSeries): List<T> =
        finder.shown(rows, { series(it).id }, { series(it).cover.sourceId })

    /**
     * What the page that [door] opened is about, null as long as that hasn't begun. Without one, or once another scan took
     * its place, it is the last scan.
     */
    fun view(door: TrackDoor?): Flow<TrackView?> = kept.changes().map { scan ->
        val own = scan.doors.find { it.at == door?.at }
        when {
            own != null -> TrackView(listOf(own.scope), scan.since, own.at, own.hidden)

            door != null && door.at > scan.since -> null

            // A scan of the library never hints at those left out
            scan.isLibrary -> TrackView(listOf(TrackScope.Library), scan.since)

            else -> TrackView(scan.doors.map { it.scope }, scan.since, hidden = scan.doors.sumOf { it.hidden })
        }
    }.distinctUntilChanged()

    /** Takes back what was tracked of the series [mangaId], as [AutoTracking.undoTracked], also when nobody waits for it. */
    suspend fun undo(mangaId: Long): List<Long> = appScope.async { auto.undoTracked(mangaId) }.await()

    // Starting and stopping it

    /** The user wants the library scanned. He is told how it ended also when there was nothing to look for. */
    fun start() {
        appScope.launch { begin(isAsked = true) }
    }

    /** The user wants to track what he picks of [scope]. Returns what tells the page for it. */
    fun open(scope: TrackScope): TrackDoor {
        // No two are of the same moment
        val last = kept.get().doors.maxOfOrNull { it.at } ?: 0
        val door = TrackDoor(scope, now().coerceAtLeast(last + 1))
        appScope.launch { begin(door) }
        return door
    }

    /** The answer to whether the library is tracked on [trackers]. With yes it is scanned. */
    fun trackLibrary(trackers: Collection<Long>, isTracked: Boolean) {
        said.setLibrary(trackers, isTracked)
        auto.waitsNoMore(trackers.toSet())
        if (isTracked) appScope.launch { begin(isAsked = false) }
    }

    /** The answer to whether MangaBaka may be asked. With yes the library is scanned, unless that one is still to be asked about. */
    fun matchWithMangaBaka(isUsed: Boolean) {
        said.setMangaBaka(isUsed)
        if (isUsed && !said.openNow().isAny) appScope.launch { begin(isAsked = false) }
    }

    private fun saidNow(): Said {
        val own = finder.own().values.mapTo(HashSet()) { it.id }
        return Said(own, said.trackedOn().filterTo(HashSet()) { it in own }, finder.asksCatalog)
    }

    /**
     * Has the library looked through. One that runs takes in what the user [said] since, or that he has a
     * [renewed][isRenewed] login. What he asked for by a door goes on standing for him to pick from, unless he
     * [asked][isAsked] for this one.
     */
    private suspend fun begin(isAsked: Boolean, isRenewed: Boolean = false) = beginning.withLock {
        untracked.answered()
        val answers = saidNow()
        val isRunning = store.hasOpen()
        val last = kept.get()
        if (isRunning && !isRenewed && last.isLibrary && last.said == answers) return@withLock
        val keepsDoors = isRunning || !isAsked
        // Where he has them go, and as privately, holds only for what he taps
        if (keepsDoors) store.hold(isHeld = choices.now.value.to != TrackTo())
        val atDoors = if (keepsDoors) store.atDoors() else emptySet()
        val series = series(atDoors) { it.hasStarted || it.id in atDoors }.sortedBy { it.mangaId !in atDoors }
        if (!isAsked && series.none { it.step != null }) return@withLock
        // One he didn't ask for leaves him what he can pick from as he has it
        if (!keepsDoors) choices.begin(series.map { it.mangaId }, isAlone = true)
        store.begin(series, goesOn = isRunning, endsDoors = !keepsDoors)
        val doors = if (keepsDoors) last.doors else emptyList()
        change {
            if (isRunning) {
                it.copy(said = answers, vain = 0, waitsFor = null, isLibrary = true)
            } else {
                Scan(now(), answers, doors = doors)
            }
        }
        if (store.hasOpen()) ScanWorker.start(context)
    }

    /** Has what is behind [door] looked through, first of all where a scan runs. */
    private suspend fun begin(door: TrackDoor) = beginning.withLock {
        val scope = door.scope
        val selected = (scope as? TrackScope.Selection)?.ids?.toSet()
        val isIn: (LibraryManga) -> Boolean = when (scope) {
            TrackScope.Library -> {
                { it.hasStarted }
            }

            is TrackScope.Category -> {
                val ids = LibraryViewUpdate.updateIds(scope.id, parents.get()) ?: setOf(scope.id);
                { series -> series.categories.any(ids::contains) }
            }

            is TrackScope.Selection -> {
                { it.id in selected!! }
            }
        }
        val series = series(atDoors = null, isIn)
        val hidden = selected?.let { finder.countHidden(it) } ?: 0
        val isRunning = store.hasOpen()
        choices.begin(series.map { it.mangaId }, isAlone = !isRunning)
        store.join(series, door.at, goesOn = isRunning)
        change {
            val mine = door.copy(hidden = hidden)
            if (isRunning) {
                it.copy(vain = 0, waitsFor = null, doors = it.doors + mine)
            } else {
                Scan(now(), saidNow(), isLibrary = false, doors = listOf(mine))
            }
        }
        if (store.hasOpen()) ScanWorker.start(context)
    }

    /**
     * What there is to look at of the series [isIn] says, those read last first, and where each begins. Those [atDoors],
     * null for all, are looked at though the user left them out: he may pick them again.
     */
    private suspend fun series(atDoors: Set<Long>?, isIn: (LibraryManga) -> Boolean): List<ScanStore.Start> {
        val library = finder.library(isIn = isIn)
        val askable = sources.askable(library)
        return library.sortedByDescending { it.lastRead }.mapNotNull { one ->
            val step = when {
                one.leftOut != null -> ScanStep.IDS.takeIf { atDoors == null || one.manga.id in atDoors }
                one.open.isEmpty() -> return@mapNotNull null
                one.manga.id in askable -> ScanStep.SOURCE
                one.byIds.isNotEmpty() || !one.isLinked -> ScanStep.IDS
                else -> return@mapNotNull null
            }
            ScanStore.Start(one.manga.id, step, one.leftOut.takeIf { step == null })
        }
    }

    /** Looks once more at the series [mangaId], as somebody gave no answer. */
    fun retry(mangaId: Long) {
        appScope.launch {
            beginning.withLock {
                store.reopen(mangaId)
                change { it.copy(vain = 0, waitsFor = null) }
                ScanWorker.start(context)
            }
        }
    }

    /** What is done stays. */
    fun cancel() {
        appScope.launch {
            beginning.withLock {
                change { it.copy(isSeen = true, waitsFor = null) }
                store.dropOpen()
                ScanWorker.cancel(context)
                if (!store.hasAny()) change { Scan(isLibrary = it.isLibrary, doors = it.doors) }
            }
        }
    }

    private fun change(to: (Scan) -> Scan) = synchronized(kept) { kept.set(to(kept.get())) }

    // The work

    /** How long the next [run] has to wait, as MangaBaka wants to be left alone. */
    val restsFor: Duration get() = finder.catalogRestsFor

    /**
     * Goes on with the scan: ids first, as they bring the most, then a series at a time from each source, from a few
     * sources at once, and last the titles, [pace] apart. The trackers are asked for one series at a time.
     */
    internal suspend fun run(longest: Duration = LONGEST, pace: Duration = PACE): AutoTracking.Outcome =
        running.withLock {
            val pass = Pass(TimeSource.Monotonic.markNow() + longest)
            auto.startsAnew()
            try {
                store.open(ScanStep.IDS).forEach { pass.follow(it) }
                coroutineScope {
                    val slots = Semaphore(SOURCES)
                    store.openAtSource().forEach { (source, series) ->
                        launch { slots.withPermit { pass.ask(source, series) } }
                    }
                }
                store.open(ScanStep.TITLE).forEach { pass.lookUp(it, pace) }
            } finally {
                turn.value = null
                withContext(NonCancellable) { auto.save() }
            }
            pass.end()
        }

    /** One [run], which stops at [end]. */
    private inner class Pass(private val end: TimeSource.Monotonic.ValueTimeMark) {
        private val following = Mutex()

        /** The sources that gave no answer again and again. */
        private val leftAlone = HashSet<Long>()

        /** Nobody has to be asked by an id any more, or MangaBaka by a title: there is no answer. */
        private var followsNoMore = false
        private var looksUpNoMore = false

        /** How often in a row there was none, and from whom last, null for MangaBaka. */
        private var unanswered = 0
        private var silent: Tracker? = null

        /** Who gave none last, by its name: what is left waits for that, though others were done after it. */
        private var waitsFor: String? = null

        private var hasMoved = false
        private var isRefused = false

        private val isTimeUp: Boolean get() = end.hasPassedNow()

        /** Has the ids of the series [id] followed, and settles it or leaves it for the look by title. */
        suspend fun follow(id: Long) {
            if (isTimeUp || followsNoMore) return
            var asked: Tracker? = null
            try {
                val manga = getManga.await(id) ?: return settle(id, ScanResult.NOTHING)
                val isPicked = store.isAwaited(id)
                if (isPicked && offer(manga)) return
                val open = finder.open(manga)
                if (open.isEmpty() || finder.leftOutAs(manga) != null) return settleClosed(manga)
                val ready = finder.ready(manga)
                // What he picks himself he doesn't have to be asked about
                val byIds = ready.filterValues { it.id !in auto.pickedOn(id) }
                if (byIds.isEmpty() && ready.isNotEmpty()) return settle(id, ScanResult.NOTHING)
                val isHis = isPicked || choices.now.value.ticks[id] == false
                val on = if (isHis) emptySet() else said.trackedOn()
                val (ticked, others) = byIds.entries.partition { it.value.id in on }
                if (ticked.isNotEmpty()) turn.value = Turn(id, ticked.map { it.value.id }, now())
                val followed = if (ticked.isEmpty()) null else auto.follow(manga) { asked = it }
                // Meanwhile he asked for it by a door: what is left is his to pick, in its turn there
                if (!isPicked && store.isAwaited(id)) return
                asked = null
                val ids = if (others.isEmpty()) emptyMap() else finder.ids(manga, others.mapTo(HashSet()) { it.key })
                // Meanwhile he may have answered
                val stillOpen = finder.open(manga) - auto.pickedOn(id).mapNotNull(TrackFinder::trackerOf)
                val left = others.filter { it.key in ids && it.key in stillOpen }
                    .associate { it.value.id to OnTracker.READY }
                store.found(id, followed?.on.orEmpty().filterValues { it != OnTracker.TRACKED } + left, now())
                val unreached = followed?.on?.entries?.find { it.value == OnTracker.UNREACHED }?.key
                if (unreached != null) return failed(id, finder.tracker(unreached), isRefused = false)
                unanswered = 0
                settle(manga, followed, isReady = left.isNotEmpty())
            } catch (e: Exception) {
                failed(id, asked, e)
            } finally {
                turn.value = null
            }
        }

        /** Has [manga] be ready again if the user left it out and its ids lead somewhere. Returns whether it is. */
        private suspend fun offer(manga: Manga): Boolean {
            val leftOut = finder.leftOutAs(manga) ?: return false
            val again = finder.readyAgain(manga)
            val ids = if (again.isEmpty()) emptyMap() else finder.ids(manga, again.keys)
            val on = again.filterKeys { it in ids }.ifEmpty { return false }
            store.found(manga.id, on.values.associate { it.id to OnTracker.READY }, now())
            settle(manga.id, ScanResult.READY, leftOut)
            return true
        }

        /** [manga] can't be put on any more: he left it out or tracked it himself, or it is locked by now. */
        private suspend fun settleClosed(manga: Manga) {
            val leftOut = finder.leftOutAs(manga)
            when {
                leftOut != null -> settle(manga.id, ScanResult.NOT_TRACKED, leftOut)
                isTracked(manga.id) -> settle(manga.id, ScanResult.TRACKED)
                else -> settle(manga.id, ScanResult.NOTHING)
            }
        }

        private suspend fun isTracked(id: Long) = store.isTracked(id, kept.get().since)

        private suspend fun settle(manga: Manga, followed: AutoTracking.Followed?, isReady: Boolean) {
            val on = followed?.on.orEmpty()
            val loggedOut = on.entries.find { it.value == OnTracker.LOGGED_OUT }?.key
            val refused = on.entries.find { it.value == OnTracker.REFUSED }?.key
            when {
                isTracked(manga.id) -> settle(manga.id, ScanResult.TRACKED)

                isReady -> settle(manga.id, ScanResult.READY)

                loggedOut != null -> settle(manga.id, ScanResult.NOT_TRACKED, NotTracked.LOGGED_OUT, loggedOut)

                refused != null ->
                    settle(manga.id, ScanResult.NOT_TRACKED, NotTracked.REFUSED, refused, followed!!.refused[refused])

                // On none it was to go on he wants it any more
                finder.links(manga).isNotEmpty() || (followed != null && on.isEmpty()) ->
                    settle(manga.id, ScanResult.NOTHING)

                // What it knows by the id it would only find again
                on.isNotEmpty() || finder.isKnownById(manga) || titles.isGivenUp(manga) ->
                    settle(manga.id, ScanResult.NOT_TRACKED, NotTracked.NO_MATCH)

                finder.asksCatalog -> move(manga.id, ScanStep.TITLE)

                else -> {
                    val isUnreached = manga.source in leftAlone || store.hasSourceFailed(manga.id, kept.get().since)
                    val why = if (isUnreached) NotTracked.SOURCE_UNREACHED else NotTracked.NO_LINKS
                    settle(manga.id, ScanResult.NOT_TRACKED, why)
                }
            }
        }

        /** Has [source] name the ids of [series], and follows those. One that wants to be left alone is. */
        suspend fun ask(source: Long, series: List<Long>) {
            var failures = 0
            for ((at, id) in series.withIndex()) {
                if (isTimeUp) return
                val answer = sources.ask(id)
                // It goes on with this one
                if (answer.hasFailed && !context.isOnline()) return
                failures = if (answer.hasFailed) failures + 1 else 0
                if (answer.hasFailed) store.sourceFailed(id, now())
                val isLeftAlone = answer == ScanSources.Answer.REFUSED || failures == MOST_FAILURES
                val isLast = isLeftAlone || (answer == ScanSources.Answer.ANSWERED && !sources.isKnown(source))
                val through = if (isLast) series.drop(at) else listOf(id)
                following.withLock {
                    if (isLeftAlone) leftAlone += source
                    through.forEach { move(it, ScanStep.IDS) }
                    through.forEach { follow(it) }
                }
                if (isLast) return
            }
        }

        /** Has MangaBaka look for the series [id] by its title, no sooner than [pace] after the one before. */
        suspend fun lookUp(id: Long, pace: Duration) {
            if (isTimeUp || looksUpNoMore) return
            try {
                val manga = getManga.await(id) ?: return settle(id, ScanResult.NOTHING)
                val open = finder.open(manga)
                when {
                    open.isEmpty() || finder.isTracked(manga) || finder.leftOutAs(manga) != null ->
                        return settleClosed(manga)

                    // Its source named one meanwhile, or he said no to MangaBaka or to what it found
                    finder.ready(manga).isNotEmpty() || !finder.asksCatalog || titles.isGivenUp(manga) ->
                        return follow(id)
                }
                val known = titles.known(manga)
                val matches = known ?: titles.search(manga)
                unanswered = 0
                val leading = matches.filter { match -> open.keys.any { it in match.ids } }
                when {
                    leading.isEmpty() -> settle(id, ScanResult.NOT_TRACKED, NotTracked.NO_MATCH)

                    // With another of its name it may not be this one
                    matches.size > 1 -> settle(id, ScanResult.NOT_TRACKED, NotTracked.SEVERAL_MATCHES)

                    else -> settle(id, ScanResult.CHECK)
                }
                if (known == null) delay(if (manga.title == manga.sourceTitle) pace else pace * 2)
            } catch (e: Exception) {
                failed(id, by = null, e)
            }
        }

        private suspend fun settle(
            id: Long,
            result: ScanResult,
            reason: NotTracked? = null,
            trackerId: Long? = null,
            words: String? = null,
        ) {
            store.settle(id, result, reason, trackerId, words)
            moved()
        }

        private suspend fun move(id: Long, to: ScanStep) {
            store.toStep(id, to)
            moved()
        }

        private fun moved() {
            hasMoved = true
            if (kept.get().waitsFor != null) change { it.copy(waitsFor = null) }
        }

        private suspend fun failed(id: Long, by: Tracker?, e: Exception) {
            currentCoroutineContext().ensureActive()
            logcat(LogPriority.WARN, e) { "Scan: a series put off" }
            failed(id, by, isRefused = e is HttpException && e.code == TOO_MANY_REQUESTS)
        }

        /** The series [id] is tried again, as [by] gave no answer, null for MangaBaka. */
        private suspend fun failed(id: Long, by: Tracker?, isRefused: Boolean) {
            silent = by
            if (context.isOnline()) {
                val why = if (by == null) NotTracked.MANGABAKA_UNREACHED else NotTracked.TRACKER_UNREACHED
                store.later(id, why, by?.id)
                waitsFor = by?.name ?: MANGABAKA
                change { it.copy(waitsFor = waitsFor) }
                if (isRefused) this.isRefused = true
                // That one isn't asked meanwhile, so nobody has to wait for it
                if ((by as? AnimePlanet)?.needsCheck == true) return
                if (!isRefused && ++unanswered < MOST_UNANSWERED) return
            }
            unanswered = 0
            followsNoMore = true
            if (by == null || !context.isOnline()) looksUpNoMore = true
        }

        suspend fun end(): AutoTracking.Outcome {
            val isDone = !store.hasOpen()
            val isInVain = !isDone && !hasMoved && !isRefused && context.isOnline()
            change { it.copy(vain = if (isInVain) it.vain + 1 else 0) }
            return when {
                isDone -> AutoTracking.Outcome.DONE

                isTimeUp && hasMoved -> AutoTracking.Outcome.MORE

                kept.get().vain < TRIES -> {
                    change { it.copy(waitsFor = waitsFor) }
                    AutoTracking.Outcome.LATER
                }

                else -> {
                    val why = if (silent == null) NotTracked.MANGABAKA_UNREACHED else NotTracked.TRACKER_UNREACHED
                    store.giveUp(kept.get().since, why, silent?.id)
                    change { it.copy(vain = 0, waitsFor = null) }
                    AutoTracking.Outcome.FAILED
                }
            }
        }
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    /** The series [mangaId] is put on [trackers], by their ids. */
    private data class Turn(val mangaId: Long, val trackers: List<Long>, val since: Long)

    /**
     * The scan [since] then, 0 when there is none, with what the user [said]; the series are in [ScanStore]. [vain]: how
     * often in a row nothing came of a [run]. [waitsFor]: who gave no answer, by its name. [isSeen]: how it ended. It has
     * all of the library, or not [isLibrary], and what is behind the [doors].
     */
    @Serializable
    private data class Scan(
        val since: Long = 0,
        val said: Said = Said(),
        val vain: Int = 0,
        val waitsFor: String? = null,
        val isSeen: Boolean = false,
        val isLibrary: Boolean = true,
        val doors: List<TrackDoor> = emptyList(),
    )

    /** The user's trackers, those the library is tracked [on], and whether MangaBaka may be asked. */
    @Serializable
    private data class Said(
        val trackers: Set<Long> = emptySet(),
        val on: Set<Long> = emptySet(),
        val asksMangaBaka: Boolean = false,
    )

    private companion object {
        /** As many as a library update has. */
        const val SOURCES = 5

        /** In a row, before a source is left alone. */
        const val MOST_FAILURES = 3

        /** In a row, before the others wait for the next time too. */
        const val MOST_UNANSWERED = 5
        const val TRIES = 5
        const val TOO_MANY_REQUESTS = 429

        /** Android stops work after ten minutes. */
        val LONGEST = 8.minutes

        /** MangaBaka takes 30 a minute by title: all at once would leave none for a page the user opens. */
        val PACE = 2.seconds

        /** Any longer without a step is said. */
        val STILL = 10.seconds
    }
}
