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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.chapters.ReadPlace
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.network.AsksUser
import neiro.series.SeriesSettings
import neiro.series.StoredSet
import neiro.story.StoryTrack
import tachiyomi.core.common.util.system.logcat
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
    internal val scans: ScanStore,
    internal val choices: ReadyChoices,
    @AppCoroutineScope internal val appScope: CoroutineScope,
) {
    /**
     * For the page of the series [mangaId], as long as [scope] lives. It does nothing before [SeriesTracking.start].
     */
    fun of(mangaId: Long, scope: CoroutineScope) = SeriesTracking(mangaId, scope, this)

    /**
     * As [SeriesTracking.track], for [manga]. [isKept] as in [AutoTracking.Pick]. Returns whether it is on its way to a
     * tracker.
     */
    internal suspend fun track(
        manga: Manga,
        match: Match,
        isPrivate: Boolean,
        only: Collection<Long>? = null,
        isKept: Boolean = false,
        onLeft: (List<String>) -> Unit = {},
    ): Boolean {
        val links = finder.links(manga)
        val was = links.map { it.trackerId to it.private } +
            auto.pendingNow(manga.id).map { it.trackerId to it.isPrivate }
        val private = was.filter { it.second }.map { it.first }
        val public = was.map { it.first } - private
        val isPrivateElsewhere = isPrivate || private.isNotEmpty()
        val isPrivateOn = { tracker: Tracker -> if (tracker.id in public) isPrivate else isPrivateElsewhere }
        val matching = finder.own().filter { (site, tracker) ->
            site in match.ids && (only == null || tracker.id in only)
        }
        val trackers = matching.filterValues { !isPrivateOn(it) || it.supportsPrivateTracking }
        // Taking the old ones off, or letting it in again, would be all that is left to do
        if (trackers.isEmpty()) {
            if (matching.isNotEmpty()) onLeft(matching.values.map { it.name })
            return false
        }
        // By a list it has to be open, on its own page he sees it
        val isHidden = !isKept && finder.isHidden(manga)
        val picks = trackers.map { (site, tracker) ->
            AutoTracking.Pick(
                trackerId = tracker.id,
                id = match.ids.getValue(site),
                isPrivate = isPrivateOn(tracker),
                isChange = links.isNotEmpty(),
                isMatched = match.isFromCatalog,
                isInLibrary = manga.favorite,
                isKept = isKept,
                isThoughHidden = isHidden,
            )
        }
        val to = picks.mapTo(HashSet()) { it.trackerId }
        val bySource = finder.bySource(manga, links) - to
        auto.unlink(manga, matched.among(manga, links) + bySource - to)
        finder.letIn(manga, to)
        // Its source would have it there again
        finder.leaveOut(manga, bySource)
        finder.keepPrivate(manga, isPrivateElsewhere)
        setAsked(manga, to.map(Long::toString))
        auto.track(manga.id, picks)
        // One tracker's own entry leads to the others'
        if (!match.isFromCatalog && finder.asksCatalog) {
            auto.trackByIds(manga, isEverywhere = false, isPrivate = isPrivateElsewhere)
        }
        return true
    }

    /**
     * Has series that a scan left [ready] tracked by their ids, each on those of the trackers it has here. With [isPrivate]
     * only where entries can be private, and as such. Returns those that stay ready: locked or in incognito by now, only on
     * trackers without private entries, or MangaBaka had to be asked anew and gave no answer. One that can go nowhere any
     * more isn't tracked.
     */
    internal suspend fun trackReady(ready: Map<Long, Set<Long>>, isPrivate: Boolean): Set<Long> =
        ready.entries.chunked(AT_ONCE).flatMapTo(HashSet()) { some ->
            val picks = some.mapNotNull { (id, on) ->
                getManga.await(id)?.let { manga -> picksOf(manga, on, isPrivate) }?.let { id to it }
            }.toMap()
            auto.trackAll(picks.filterValues { it.isNotEmpty() })
            scans.taken(picks.keys)
            some.map { it.key } - picks.keys
        }

    private suspend fun picksOf(manga: Manga, on: Set<Long>, isPrivate: Boolean): List<AutoTracking.Pick>? {
        if (finder.isHidden(manga)) return null
        val isKeptPrivate = isPrivate || finder.isPrivate(manga)
        val left = on - auto.pickedOn(manga.id)
        val trackers = finder.open(manga, isAgain = true, isPrivate).filterValues { it.id in left }
        val ids = try {
            finder.ids(manga, trackers.keys)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "A ready series put off" }
            return null
        }
        val bySource = finder.sourceIds(manga)
        val picks = trackers.mapNotNull { (site, tracker) ->
            AutoTracking.Pick(
                trackerId = tracker.id,
                id = ids[site] ?: return@mapNotNull null,
                isPrivate = isKeptPrivate,
                isMatched = site !in bySource,
                isInLibrary = true,
                isKept = true,
            )
        }
        if (picks.isEmpty()) {
            val open = left - finder.links(manga).mapTo(HashSet()) { it.trackerId }
            val loggedOut = open.find { finder.loggedIn(it) == null }
            when {
                // He tracked it himself
                open.isEmpty() -> Unit

                loggedOut != null -> scans.leadsNowhere(manga.id, NotTracked.LOGGED_OUT, loggedOut)

                trackers.isEmpty() -> return null

                finder.asksCatalog -> scans.leadsNowhere(manga.id, NotTracked.NO_MATCH, trackerId = null)

                else -> scans.leadsNowhere(manga.id, NotTracked.NO_LINKS, trackerId = null)
            }
            return picks
        }
        val to = picks.mapTo(HashSet()) { it.trackerId }
        finder.letIn(manga, to)
        if (isPrivate) finder.keepPrivate(manga)
        setAsked(manga, to.map(Long::toString))
        return picks
    }

    /** As [SeriesTracking.noneOfThese], for [manga]. */
    internal suspend fun noneOfThese(manga: Manga) {
        setAsked(manga, listOf(TitleLookup.NO_MATCH))
        scans.noneOf(manga.id)
    }

    internal fun setAsked(manga: Manga, what: List<String>) = settings.set(
        SeriesKey.of(manga),
        SeriesSettings.TRACKING_ASKED,
        StoredSet.encode(titles.asked(manga) + what),
    )

    private companion object {
        /** So many are on their way before more are gone through: what is, is tracked though the app is closed. */
        const val AT_ONCE = 100
    }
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

    /** The trackers he was asked about while this page is open: what he is asked stays until that is answered. */
    private val askedHere = MutableStateFlow<Set<Long>>(emptySet())

    /** The ids this page knows of the series. */
    @Volatile
    private var ids: Map<MangaTracker, String> = emptyMap()

    /** What MangaBaka is asked for those of the trackers in question, once while the page is open: whether it answered. */
    @Volatile
    private var idLookup: Deferred<Boolean>? = null
    private val idsAsked = MutableStateFlow<AutoTracking.Fill?>(null)

    /** What he is to be asked about by the series' ids. Beside the basis: what goes by that isn't begun anew for it. */
    private val asksByIds = MutableStateFlow<TrackPopup.Named?>(null)
    private var job: Job? = null

    /** How often it was to look again. */
    private val lookups = MutableStateFlow(0)

    /** The page is drawn, and not moving any more. */
    fun start() {
        if (job != null) return
        app.auto.open(mangaId)
        job = scope.launch(dispatcher) {
            val adding = MutableStateFlow<Adding?>(null)
            launch {
                combine(app.auto.fill(mangaId), idsAsked) { fill, asked -> fill ?: asked }.toAdding()
                    .collect { adding.value = it }
            }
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

        /** It is looked for as [title], for the [trackers]; he may be asked by itself about those on [unasked]. */
        data class Unnamed(val title: String, val trackers: Map<MangaTracker, Long>, val unasked: Set<Long>) : Basis
    }

    private fun basis(): Flow<Basis> {
        val series = app.getManga.subscribe(mangaId).distinctUntilChanged()
        val links = combine(app.getTracks.subscribe(mangaId), app.auto.pending(mangaId)) { _, _ -> }
        val answers = combine(app.said.changes, app.trackerManager.loggedInTrackersFlow(), idsAsked) { _, _, _ -> }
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
            val mine = ReadPlace.of(app.getChapters.await(mangaId))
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
            asksByIds.value = askByIds(manga, pending)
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
            asksByIds.value = askByIds(manga, pending)
            return Basis.Named(byIds.map { it.id }, named.map { it.id })
        }
        val ids = trackers.mapValues { it.value.id }
        if (app.finder.isKnownById(manga)) return Basis.NotFound
        if (app.finder.isQuiet(manga) || app.titles.isGivenUp(manga)) return Basis.Plain
        // What he wants private isn't asked about with a button that makes it public
        val isAskedAbout = SHOWN_ONCE !in app.titles.asked(manga) && !app.finder.isPrivate(manga)
        val unasked = if (isAskedAbout) unasked(manga, isTrackedToo = true) else emptyMap()
        return Basis.Unnamed(manga.title, ids, unasked.values.mapTo(HashSet()) { it.id })
    }

    /**
     * The trackers [manga] isn't on that he may be asked about by itself: not skipped, and not asked about before this
     * page was opened. [isTrackedToo] as in [TrackingAnswers.askedAbout].
     */
    private suspend fun unasked(manga: Manga, isTrackedToo: Boolean): Map<MangaTracker, Tracker> {
        val about = app.said.askedAbout(isTrackedToo)
        if (about.isEmpty()) return emptyMap()
        val asked = app.titles.asked(manga)
        return app.finder.open(manga)
            .filterValues { it.id in about && ("${it.id}" !in asked || it.id in askedHere.value) }
    }

    /**
     * What he is to be asked by itself: whether [manga] goes on the trackers its ids lead to. What its source names is
     * there at once, and MangaBaka is asked for the others.
     */
    private suspend fun askByIds(manga: Manga, pending: List<AutoTracking.Pick>): TrackPopup.Named? {
        val trackers = unasked(manga, isTrackedToo = false).filterValues { it.id !in pending.map { it.trackerId } }
        if (trackers.isEmpty()) return null
        val known = app.finder.known(manga, before = ids)
        ids = known.ids
        val on = trackers.filterKeys { it in known.ids }
        val others = trackers.filterKeys { it !in known.ids && it in MangaBakaCatalog.TRACKERS }
        if (!known.isAll && others.isNotEmpty()) lookUpIds(manga, others.keys)
        val looking = if (!known.isAll && idsAsked.value?.isAsking == true) others else emptyMap()
        return TrackPopup.Named(on.values.map { it.id }, looking.values.map { it.id }).takeIf { on.isNotEmpty() }
    }

    /** Has MangaBaka say the ids of [manga] on [sites]. It goes on when the page is left, which has them the next time. */
    private fun lookUpIds(manga: Manga, sites: Set<MangaTracker>) {
        if (idLookup != null || !app.context.isOnline()) return
        idsAsked.value = AutoTracking.Fill(isAsking = true)
        idLookup = app.appScope.async {
            try {
                val found = withTimeoutOrNull(PATIENCE) { app.finder.ids(manga, sites, byLinked = true) }
                if (found != null) app.finder.saveAnswers()
                found != null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "MangaBaka: no answer about an id" }
                false
            } finally {
                idsAsked.value = AutoTracking.Fill(isAsking = false)
            }
        }
    }

    private suspend fun FlowCollector<TrackState>.show(basis: Basis, adding: Flow<Adding?>) {
        when (basis) {
            Basis.Nothing -> emit(TrackState.Nothing)

            Basis.Plain -> emit(TrackState.Untracked())

            is Basis.Named -> emitAll(
                combine(adding, asksByIds) { adding, asks ->
                    val lookup = if (adding?.isSearching == true) Lookup.Searching else Lookup.None
                    TrackState.Untracked(basis.byIds, basis.named, lookup, asks)
                },
            )

            Basis.NotFound -> emit(TrackState.Untracked(lookup = Lookup.NoMatch))

            is Basis.On -> emitAll(
                combine(
                    adding,
                    app.auto.canUndo(mangaId),
                    if (basis.isWaiting) isWorking() else flowOf(false),
                    asksByIds,
                ) { adding, canUndo, isWorking, asks ->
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
                        asks,
                    )
                },
            )

            is Basis.Unnamed -> emitAll(lookup(basis).map { TrackState.Untracked(lookup = it, asks = asks(it, basis)) })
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
        emitAll(app.titles.answers(manga).map { resultOf(basis, it) })
    }

    private suspend fun FlowCollector<Lookup>.lookUp(manga: Manga, basis: Basis.Unnamed) {
        val known = app.titles.known(manga)
        if (known != null) return emit(resultOf(basis, known))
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
        val found = answer.matches?.let { resultOf(basis, it) }
        emit(found ?: if (answer.isLost) Lookup.Offline else Lookup.None)
    }

    /** Whether the one comic with its name is the series. With another of its name it may not be this one. */
    private fun asks(found: Lookup, basis: Basis.Unnamed): TrackPopup.Same? {
        if (found !is Lookup.One || !found.isOnly) return null
        val on = found.trackerIds.filter { it in basis.unasked }
        return if (on.isEmpty()) null else TrackPopup.Same(found.match, on)
    }

    private fun resultOf(basis: Basis.Unnamed, found: List<Match>): Lookup {
        // The list has only those that can be tracked
        val on = found.associateWith { match -> basis.trackers.filterKeys { it in match.ids }.values.toList() }
            .filterValues { it.isNotEmpty() }
        return when (on.size) {
            0 -> Lookup.NoMatch

            // With another of its name it may not be this one
            1 -> Lookup.One(on.keys.single(), on.values.single(), isOnly = found.size == 1)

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

    /** He was asked about [trackers]: he isn't by itself again. */
    fun asked(trackers: Collection<Long>) {
        askedHere.update { it + trackers }
        act { app.setAsked(it, trackers.map(Long::toString)) }
    }

    /** Track in the popup: it goes on the trackers that has, once MangaBaka has said it those it is still asked for. */
    fun track(question: TrackPopup.Named, isPrivate: Boolean = false) {
        asked(question.trackerIds)
        act { manga ->
            if (isPrivate) app.finder.keepPrivate(manga)
            pick(manga, question.trackerIds, isPrivate)
            val lookup = idLookup
            if (question.looking.isEmpty() || lookup == null) return@act
            // Without an answer he is asked about them another time
            if (!lookup.await()) return@act
            asked(question.looking)
            val now = app.getManga.await(mangaId) ?: return@act
            val on = app.finder.links(now).map { it.trackerId } + app.auto.pendingNow(mangaId).map { it.trackerId }
            // He took it back
            if (question.trackerIds.none { it in on }) return@act
            ids = app.finder.known(now, before = ids).ids
            pick(now, question.looking, isPrivate)
        }
    }

    /** Has [manga] linked by its [ids] on those of [trackers] where it may be; privately too where it is so elsewhere. */
    private suspend fun pick(manga: Manga, trackers: List<Long>, isPrivate: Boolean) {
        val bySource = app.finder.sourceIds(manga)
        val isKeptPrivate = isPrivate || app.finder.isPrivate(manga)
        val picks = app.finder.open(manga).filterValues { it.id in trackers }.mapNotNull { (site, tracker) ->
            val id = ids[site] ?: return@mapNotNull null
            AutoTracking.Pick(
                trackerId = tracker.id,
                id = id,
                isPrivate = isKeptPrivate,
                isMatched = site !in bySource,
                isInLibrary = true,
            )
        }
        if (picks.isNotEmpty()) app.auto.track(mangaId, picks)
    }

    /** Skip: it is never put on any of the [question]'s trackers by itself. */
    fun skip(question: TrackPopup.Named) {
        asked(question.all)
        act { app.auto.skip(it, question.all.toSet()) }
    }

    /** Whether the library isn't tracked on some tracker of his. */
    val canBeAutomatic: Boolean get() = app.said.notTracked().isAny

    /** The popup's Don't ask: none comes by itself any more. */
    fun askNoMore() = app.said.asksToTrack.set(false)

    /**
     * Track, where that is all it takes ([TrackState.Untracked.isOneTap]); with [isPrivate] only where entries can be
     * private, as in [track] and [trackOn] too.
     */
    fun track(isPrivate: Boolean = false) = act { app.auto.trackByIds(it, isPrivate = isPrivate) }

    /**
     * Tracks it as [match], on all trackers that has it on, or [only] on those of them. One that is tracked already is
     * put on this entry instead, and comes off the trackers that only the wrong match, or the source, had it on. The
     * user's lists keep the entries they had. A tracker it was on keeps it as private or public as it was; if it was
     * private on any, a new one gets it private too or not at all. Where that leaves none it stays as it is, and [onLeft]
     * gets the names of those that have no private entries.
     */
    fun track(
        match: Match,
        isPrivate: Boolean = false,
        only: List<Long>? = null,
        onLeft: (List<String>) -> Unit = {},
    ) = act { manga -> val _ = app.track(manga, match, isPrivate, only, onLeft = onLeft) }

    /** Puts it on [match] on the tracker [trackerId], whose own search gave it, and leaves the others as they are. */
    fun trackOn(trackerId: Long, match: Match, isPrivate: Boolean = false) = act { manga ->
        val id = TrackFinder.trackerOf(trackerId)?.let { match.ids[it] } ?: return@act
        val isChange = app.finder.links(manga).any { it.trackerId == trackerId }
        app.finder.letIn(manga, setOf(trackerId))
        if (isPrivate) app.finder.keepPrivate(manga)
        app.setAsked(manga, listOf("$trackerId"))
        val pick = AutoTracking.Pick(
            trackerId = trackerId,
            id = id,
            isPrivate = isPrivate,
            isChange = isChange,
            isInLibrary = manga.favorite,
            isThoughHidden = app.finder.isHidden(manga),
        )
        app.auto.track(mangaId, listOf(pick))
    }

    /** None of these: it is neither asked about nor looked for by itself again. */
    fun noneOfThese() = act { app.noneOfThese(it) }

    /** [onLeft] gets the names of the trackers whose lists stay as they are, though it was put there. */
    fun undo(onLeft: (List<String>) -> Unit = {}) = act { manga ->
        val left = app.auto.undo(manga)
        if (left.isNotEmpty()) onLeft(left.map(app.finder::nameOf))
    }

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
        val _ = app.appScope.launch(AsksUser().context) { app.getManga.await(mangaId)?.let { block(it) } }
    }

    private companion object {
        /** The popup for a match by its name was there, in 0.21.3.48 and 49, which didn't count for each tracker. */
        const val SHOWN_ONCE = "shown"

        /** How long MangaBaka is waited for: it may want ten seconds to itself first. */
        val PATIENCE = 20.seconds

        /** What takes no longer isn't said to be searched, and what is said stands for at least as long as [SHOWN]. */
        val QUICK = 500.milliseconds
        val SHOWN = 600.milliseconds
        val SOURCE_WAIT = 5.seconds

        /** How long a series that waits is said to be worked on, and before the work has started. */
        val WORKING = 10.seconds
        val STARTING = 2.seconds
    }
}
