package neiro.track

import android.content.Context
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.metro.AppCoroutineScope
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import neiro.story.StoryTrack
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.interactor.GetTracks
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Makes a [SeriesTracking] for each page. */
@Inject
@SingleIn(AppScope::class)
class SeriesTrackings(
    internal val context: Context,
    internal val getManga: GetManga,
    internal val getTracks: GetTracks,
    internal val getChapters: GetChaptersByMangaId,
    internal val getIncognito: GetIncognitoState,
    internal val trackerManager: TrackerManager,
    internal val settings: SeriesSettings,
    internal val said: TrackingAnswers,
    internal val finder: TrackFinder,
    internal val titles: TitleLookup,
    internal val auto: AutoTracking,
    internal val matched: MatchedLinks,
    internal val changes: ListChanges,
    internal val catalog: MangaBakaCatalog,
    internal val shown: SeriesTracks,
    @AppCoroutineScope internal val appScope: CoroutineScope,
) {
    /**
     * For the page of the series [mangaId], as long as [scope] lives. It does nothing before [SeriesTracking.start].
     */
    fun of(mangaId: Long, scope: CoroutineScope) = SeriesTracking(mangaId, scope, this)
}

/**
 * Tracking on the page of the series [mangaId]: its [state], and what the user can do about it. All work is done off
 * the main thread, and what he asks for goes on when the page is left.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesTracking internal constructor(
    private val mangaId: Long,
    private val scope: CoroutineScope,
    private val app: SeriesTrackings,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: TimeSource = TimeSource.Monotonic,
) {
    private val mutableState = MutableStateFlow<TrackState?>(null)

    /** Null until it is known: nothing is worked out before [start]. */
    val state: StateFlow<TrackState?> = mutableState.asStateFlow()

    /** The trackers whose link MangaBaka gave the id of, by their ids. */
    val matched: Flow<Set<Long>> = combine(app.getTracks.subscribe(mangaId), app.settings.changes()) { tracks, _ ->
        app.getManga.await(mangaId)?.let { app.matched.among(it, tracks) }.orEmpty()
    }.distinctUntilChanged()

    /** The popup came up while this page is open. */
    private val isShown = MutableStateFlow(false)
    private var job: Job? = null

    /** How often it was to look again. */
    private val lookups = MutableStateFlow(0)

    /** The page is drawn, and not moving any more. */
    fun start() {
        if (job != null) return
        app.auto.open(mangaId)
        job = scope.launch(dispatcher) {
            val adding = MutableStateFlow<Adding?>(null)
            launch { app.auto.fill(mangaId).toAdding().collect { adding.value = it } }
            launch {
                // One the source names only now follows too
                app.getManga.subscribe(mangaId).map { it.trackers }.distinctUntilChanged()
                    .collect { app.auto.consider(mangaId) }
            }
            basis().transformLatest { show(it, adding) }.collect { mutableState.value = it }
        }
    }

    /** The page is left: what was linked can't be undone from there any more. */
    fun close() {
        val job = job ?: return
        this.job = null
        job.cancel()
        app.auto.close(mangaId)
    }

    // What it shows

    /** What the state goes by, besides what is being looked for. */
    private sealed interface Basis {
        data object Nothing : Basis
        data class On(
            val tracks: List<StoryTrack>,
            val furthest: StoryTrack,
            val points: Int?,
            val isWaiting: Boolean,
        ) : Basis

        /** Its ids lead to the trackers [byIds], those of its source to the ones [named]. */
        data class Named(val byIds: List<Long>, val named: List<Long>) : Basis

        /** MangaBaka knows it on none of his trackers. */
        data object NotFound : Basis

        /** The user has to look for it himself. */
        data object Plain : Basis

        /** It is looked for as [title], for the [trackers]; the popup [mayOpen] by itself unless he took it off before. */
        data class Unnamed(val title: String, val trackers: Map<MangaTracker, Long>, val mayOpen: Boolean) : Basis
    }

    private fun basis(): Flow<Basis> {
        val series = app.getManga.subscribe(mangaId).distinctUntilChanged()
        val links = combine(app.getTracks.subscribe(mangaId), app.auto.pending(mangaId)) { _, _ -> }
        val answers =
            combine(app.said.trackedOn, app.said.matches, app.trackerManager.loggedInTrackersFlow()) { _, _, _ -> }
        val hidden = combine(
            HiddenSeries.locked,
            series.map { it.source }.distinctUntilChanged().transformLatest { emitAll(app.getIncognito.subscribe(it)) },
        ) { _, _ -> }
        val tried =
            combine(app.auto.isInLine(mangaId), app.auto.failed.changes().map { "$mangaId" in it }, ::Pair)
        return combine(
            series,
            links,
            answers,
            hidden,
            combine(tried.distinctUntilChanged(), app.settings.changes()) { _, _ -> },
        ) { _, _, _, _, _ -> }.conflate().map { basisNow() }.distinctUntilChanged()
    }

    private suspend fun basisNow(): Basis {
        val manga = app.getManga.await(mangaId) ?: return Basis.Nothing
        val pending = app.auto.pendingNow(mangaId)
        val tracks = app.getTracks.await(mangaId)
        val shown = app.shown.of(tracks, pending)
        // Those that link by themselves stand only where there is no other
        val own = shown.filter { it.site != null }.ifEmpty { shown }
        if (own.isNotEmpty()) {
            val mine = ListEntry.placeOf(app.getChapters.await(mangaId))
            // What isn't on a list yet has no status
            val linked = own.filter { track -> tracks.any { it.trackerId == track.trackerId } }
            val furthest = furthest(linked, mine) ?: own.first()
            val scored = furthest(own.filter { it.score != null }, mine)
            val points = tracks.find { it.trackerId == scored?.trackerId }?.let { link ->
                val tracker = app.finder.loggedIn(link.trackerId) ?: return@let null
                // As he picked it, as long as the tracker has the nearest to that
                pickedScore(manga)?.takeIf { ListChanges.isScoredWith(tracker, link, it) }
                    ?: tracker.get10PointScore(link).roundToInt()
            }
            return Basis.On(own, furthest, points, isWaiting = linked.isEmpty())
        }
        val trackers = app.finder.unlinked(manga)
        if (!manga.favorite || trackers.isEmpty()) return Basis.Nothing
        val hasFailed = "$mangaId" in app.auto.failed.get()
        val byIds = app.finder.byIds(manga)
        if (byIds.isNotEmpty()) {
            if (hasFailed) return Basis.Plain
            val bySource = app.finder.sourceIds(manga)
            val named = byIds.filter { TrackFinder.trackerOf(it.id) in bySource }
            return Basis.Named(byIds.map { it.id }, named.map { it.id })
        }
        val ids = trackers.mapValues { it.value.id }
        val isAsked = app.finder.asksCatalog && app.finder.named(manga).keys.any { it in MangaBakaCatalog.ASKED_BY }
        if (isAsked) return Basis.NotFound
        if (app.finder.isQuiet(manga) || NO_MATCH in asked(manga)) return Basis.Plain
        val mayOpen = !app.finder.isLeftOut(manga) && app.finder.open(manga).isNotEmpty()
        return Basis.Unnamed(manga.title, ids, mayOpen)
    }

    private suspend fun FlowCollector<TrackState>.show(basis: Basis, adding: Flow<Adding?>) {
        when (basis) {
            Basis.Nothing -> emit(TrackState.Nothing)

            Basis.Plain -> emit(TrackState.Untracked())

            is Basis.Named -> emitAll(
                adding.map {
                    val lookup = if (it?.isSearching == true) Lookup.Searching else Lookup.None
                    TrackState.Untracked(basis.byIds, basis.named, lookup)
                },
            )

            Basis.NotFound -> emit(TrackState.Untracked(lookup = Lookup.NoMatch))

            is Basis.On -> emitAll(
                combine(
                    adding,
                    app.auto.canUndo(mangaId),
                    if (basis.isWaiting) isWorking() else flowOf(false),
                ) { adding, canUndo, isWorking ->
                    val status = ListStatus.of(basis.furthest.status)
                    TrackState.Tracked(
                        basis.tracks,
                        basis.furthest,
                        status,
                        basis.points,
                        adding,
                        canUndo,
                        basis.isWaiting,
                        isWorking,
                    )
                },
            )

            is Basis.Unnamed -> emitAll(
                combine(lookup(basis), isShown) { lookup, isShown ->
                    val now = if (lookup is Lookup.One && isShown) lookup.copy(opens = false) else lookup
                    TrackState.Untracked(lookup = now)
                },
            )
        }
    }

    /** Whether a series that waits is being put on the lists: a while from now and from each start, as it may take long. */
    private fun isWorking(): Flow<Boolean> = AutoTrackingWorker.isRunning(app.context).withoutGaps().withIndex()
        .transformLatest { (at, isRunning) ->
            val isAboutToRun = at == 0 && app.context.isOnline()
            if (isRunning || isAboutToRun) {
                emit(true)
                delay(if (isRunning) WORKING else STARTING)
            }
            emit(false)
        }.distinctUntilChanged()

    private fun lookup(basis: Basis.Unnamed): Flow<Lookup> = lookups.transformLatest {
        val manga = app.getManga.await(mangaId) ?: return@transformLatest
        lookUp(manga, basis)
        // The list may get an answer after there was none
        emitAll(app.titles.answers(manga).map { resultOf(manga, basis, it) })
    }

    private suspend fun FlowCollector<Lookup>.lookUp(manga: Manga, basis: Basis.Unnamed) {
        val known = app.titles.known(manga)
        if (known != null) return emit(resultOf(manga, basis, known))
        emit(Lookup.None)
        // It goes on, and if it names the series this starts over
        val source = app.titles.askSource(mangaId)
        val _ = withTimeoutOrNull(SOURCE_WAIT) { source.join() }
        if (!app.context.isOnline()) return emit(Lookup.Offline)
        val asked = app.titles.find(manga)
        val isQuick = withTimeoutOrNull(QUICK) { asked.join() } != null
        if (!isQuick) {
            emit(Lookup.Searching)
            val since = clock.markNow()
            asked.join()
            delay(SHOWN - since.elapsedNow())
        }
        val answer = asked.await()
        val found = answer.matches?.let { resultOf(manga, basis, it) }
        emit(found ?: if (answer.isLost) Lookup.Offline else Lookup.None)
    }

    private fun resultOf(manga: Manga, basis: Basis.Unnamed, found: List<Match>): Lookup {
        // The list has only those that can be tracked
        val on = found.associateWith { match -> basis.trackers.filterKeys { it in match.ids }.values.toList() }
            .filterValues { it.isNotEmpty() }
        return when (on.size) {
            0 -> Lookup.NoMatch

            // With another of its name it may not be this one
            1 -> {
                val opens = basis.mayOpen && found.size == 1 && asked(manga).isEmpty()
                Lookup.One(on.keys.single(), on.values.single(), opens)
            }

            else -> Lookup.Several(on.size)
        }
    }

    /** An answer that comes quickly isn't said: what is linked shows it. */
    private fun Flow<AutoTracking.Fill?>.toAdding(): Flow<Adding?> {
        var since: TimeMark? = null
        return transformLatest { fill ->
            if (fill?.isAsking == true) {
                if (since == null) {
                    emit(null)
                    delay(QUICK)
                    since = clock.markNow()
                }
                emit(Adding(isSearching = true))
                return@transformLatest
            }
            val shown = since
            since = null
            if (shown == null || fill == null) return@transformLatest emit(null)
            delay(SHOWN - shown.elapsedNow())
            emit(fill.added.takeIf { it.isNotEmpty() }?.let { Adding(isSearching = false, it) })
        }
    }

    /** Looks for it as from the start, after [Lookup.Offline]. */
    fun lookAgain() = lookups.update { it + 1 }

    // What the user does

    /** The popup came up by itself, or he opened it: it doesn't by itself again. */
    fun popupShown() {
        isShown.value = true
        act { setAsked(it) }
    }

    /**
     * Track, where that is all it takes ([TrackState.Untracked.isOneTap]); with [isPrivate] only where entries can be
     * private, as in [track] and [trackOn] too.
     */
    fun track(isPrivate: Boolean = false) = act { app.auto.trackByIds(it, isPrivate = isPrivate) }

    /**
     * Tracks it as [match], on all trackers that has it on. One that is tracked already is put on this entry instead,
     * and comes off the trackers that only the wrong match, or the source, had it on. The user's lists keep the entries
     * they had. A tracker it was on keeps it as private or public as it was; if it was private on any, a new one gets it
     * private too or not at all. Where that leaves none it stays as it is, and [onLeft] gets the names of those that have
     * no private entries.
     */
    fun track(match: Match, isPrivate: Boolean = false, onLeft: (List<String>) -> Unit = {}) = act { manga ->
        val links = app.finder.links(manga)
        val was = links.map { it.trackerId to it.private } +
            app.auto.pendingNow(mangaId).map { it.trackerId to it.isPrivate }
        val private = was.filter { it.second }.map { it.first }
        val public = was.map { it.first } - private
        val isPrivateElsewhere = isPrivate || private.isNotEmpty()
        val isPrivateOn = { tracker: Tracker -> if (tracker.id in public) isPrivate else isPrivateElsewhere }
        val matching = app.finder.own().filterKeys { it in match.ids }
        val trackers = matching.filterValues { !isPrivateOn(it) || it.supportsPrivateTracking }
        // Taking the old ones off would be all that is left to do
        if (trackers.isEmpty() && matching.isNotEmpty()) return@act onLeft(matching.values.map { it.name })
        val picks = trackers.map { (site, tracker) ->
            AutoTracking.Pick(
                trackerId = tracker.id,
                id = match.ids.getValue(site),
                isPrivate = isPrivateOn(tracker),
                isChange = links.isNotEmpty(),
                isMatched = match.isFromCatalog,
                isInLibrary = manga.favorite,
            )
        }
        val to = picks.mapTo(HashSet()) { it.trackerId }
        val bySource = app.finder.bySource(manga, links) - to
        app.auto.unlink(manga, app.matched.among(manga, links) + bySource - to)
        app.finder.letIn(manga, to)
        // Its source would have it there again
        app.finder.leaveOut(manga, bySource)
        app.finder.keepPrivate(manga, isPrivateElsewhere)
        setAsked(manga)
        app.auto.track(mangaId, picks)
        // One tracker's own entry leads to the others'
        if (!match.isFromCatalog && app.finder.asksCatalog) {
            app.auto.trackByIds(manga, isEverywhere = false, isPrivate = isPrivateElsewhere)
        }
    }

    /** Puts it on [match] on the tracker [trackerId], whose own search gave it, and leaves the others as they are. */
    fun trackOn(trackerId: Long, match: Match, isPrivate: Boolean = false) = act { manga ->
        val id = TrackFinder.trackerOf(trackerId)?.let { match.ids[it] } ?: return@act
        val isChange = app.finder.links(manga).any { it.trackerId == trackerId }
        app.finder.letIn(manga, setOf(trackerId))
        if (isPrivate) app.finder.keepPrivate(manga)
        setAsked(manga)
        val pick = AutoTracking.Pick(
            trackerId = trackerId,
            id = id,
            isPrivate = isPrivate,
            isChange = isChange,
            isInLibrary = manga.favorite,
        )
        app.auto.track(mangaId, listOf(pick))
    }

    /** None of these: it is neither asked about nor looked for by itself again. */
    fun noneOfThese() = act { setAsked(it, NO_MATCH) }

    fun undo() = act { app.auto.undo(it) }

    /**
     * Takes it off all trackers, with [isOffLists] also off the lists; [onLeft] gets the names of those it is still on.
     */
    fun stop(isOffLists: Boolean, onLeft: (List<String>) -> Unit) = act { manga ->
        val left = app.auto.stop(manga, isOffLists)
        if (isOffLists && left.isNotEmpty()) onLeft(left.map(app.finder::nameOf))
    }

    /** The statuses to choose from on the trackers it is on. */
    suspend fun statuses(): List<ListStatus> = app.getManga.await(mangaId)?.let { app.changes.statuses(it) }.orEmpty()

    /**
     * [onLeft] gets what there is to say of the trackers that were left as they are, and their names, and [onRefused] the
     * name of one that said why itself, and its words.
     */
    fun setStatus(
        status: ListStatus,
        onLeft: (StringResource, List<String>) -> Unit,
        onRefused: (String, String) -> Unit = { _, _ -> },
    ) = act { manga ->
        say(app.changes.setStatus(manga, status) { id, said -> onRefused(app.finder.nameOf(id), said) }, onLeft)
    }

    /** [points] of 10, 0 for none; the others as in [setStatus]. */
    fun setScore(
        points: Int,
        onLeft: (StringResource, List<String>) -> Unit,
        onRefused: (String, String) -> Unit = { _, _ -> },
    ) = act { manga ->
        val picked = points.takeIf { it > 0 }?.toString()
        app.settings.set(SeriesKey.of(manga), SeriesSettings.TRACKING_SCORE, picked)
        say(app.changes.setScore(manga, points) { id, said -> onRefused(app.finder.nameOf(id), said) }, onLeft)
    }

    private fun pickedScore(manga: Manga): Int? =
        app.settings.get(SeriesKey.of(manga), SeriesSettings.TRACKING_SCORE)?.toIntOrNull()

    private fun say(left: Map<StringResource, List<Long>>, onLeft: (StringResource, List<String>) -> Unit) =
        left.forEach { (what, ids) -> onLeft(what, ids.map(app.finder::nameOf)) }

    internal suspend fun manga(): Manga? = app.getManga.await(mangaId)

    /** The list to pick its entry from, in [scope]; [only] that on one tracker. */
    fun list(scope: CoroutineScope, only: Long? = null): MatchList {
        val isKnownEmpty = (state.value as? TrackState.Untracked)?.lookup == Lookup.NoMatch
        return MatchList(mangaId, scope, app, isKnownEmpty, dispatcher, only)
    }

    private fun act(block: suspend (Manga) -> Unit) {
        val _ = app.appScope.launch { app.getManga.await(mangaId)?.let { block(it) } }
    }

    /** What the user was asked about [manga]: anything means that the popup, or the tray before it, was there. */
    private fun asked(manga: Manga): Set<String> = app.settings.get(SeriesKey.of(manga), SeriesSettings.TRACKING_ASKED)
        ?.let(SeriesSettingsImport::decodeSet)
        .orEmpty()

    private fun setAsked(manga: Manga, what: String = SHOWN_ONCE) = app.settings.set(
        SeriesKey.of(manga),
        SeriesSettings.TRACKING_ASKED,
        SeriesSettingsImport.encodeSet(asked(manga) + what),
    )

    private companion object {
        const val SHOWN_ONCE = "shown"
        const val NO_MATCH = "none"

        /** What takes no longer isn't said to be searched, and what is said stands for at least as long as [SHOWN]. */
        val QUICK = 500.milliseconds
        val SHOWN = 600.milliseconds
        val SOURCE_WAIT = 5.seconds

        /** How long a series that waits is said to be worked on, and before the work has started. */
        val WORKING = 10.seconds
        val STARTING = 2.seconds
    }
}
