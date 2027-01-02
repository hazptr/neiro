package neiro.track

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.combineTransform
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * The page about the scan: what it shows, and what its buttons do. It is for what is behind the door [opened], or without
 * one for all. [isAnswer]: the user came from the question whether his library is tracked. [sourceName] is asked by a
 * source's id.
 */
internal class TrackPageModel(
    private val scan: LibraryScan,
    private val app: SeriesTrackings,
    private val zone: TimeZone,
    private val sourceName: suspend (Long) -> String,
    opened: TrackDoor? = null,
    private val isAnswer: Boolean = false,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val door = MutableStateFlow(opened)
    private val undoing = MutableStateFlow(emptySet<Long>())
    private val isHeld = MutableStateFlow(false)
    private val sources = HashMap<Long, String>()

    /** The series he had tracked by their ids from here, and on which trackers, by their ids. */
    private val tried = MutableStateFlow(emptyMap<Long, Set<Long>>())

    /** What he settled in Ready or Check until the scan has it so, by whether it is to be tracked. */
    private val answered = MutableStateFlow(emptyMap<Long, Boolean>())
    private var answering: Job? = null

    /** Those of Check he saw and neither ticked nor unticked, the last at the end. */
    private val passed = MutableStateFlow(emptyList<Long>())

    /** What he changed in Ready and Check. */
    val choices: StateFlow<ReadyChoices.Choices> get() = app.choices.now

    /** How far he is with the ready ones: only asked anew for them once he reads on. */
    private val readTo = HashMap<Long, ReadTo>()
    private val readings = app.scans.readings().transform {
        emit(Any())
        // A library update writes all the time
        delay(BETWEEN_READINGS)
    }
    private var readAt: Any? = null

    /** The rows of each list as they were shown last. */
    private var shown = emptyMap<TrackTab, List<TrackItem.Row>>()

    private val tracking = combine(
        app.auto.atWork,
        AutoTrackingWorker.isRunning(app.context).withoutGaps(),
        combine(app.auto.failed.changes(), tried) { failed, tried ->
            tried.mapValues { (id, on) ->
                on.joinToString(transform = app.finder::nameOf).takeIf { "$id" in failed }
            }
        },
        combine(app.said.trackedOn, app.said.matches) { _, _ -> },
    ) { atWork, isWorking, tried, _ -> Triple(atWork, isWorking, tried) }

    /** What there is of the [view] the page is about. */
    private class Seen(val view: TrackView, val scan: ScanState, val results: ScanResults)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val seen = combineTransform(scan.state, scan.results, door.flatMapLatest(scan::view)) { state, all, view ->
        if (view == null) return@combineTransform emit(null)
        // The lists follow in a moment
        if (state is ScanState.Over && all.isOpen) return@combineTransform
        val results = view.door?.let(all::of) ?: all
        // Counted from the lists, as the scan's own numbers come apart from them and are of all it went through
        val over = (state as? ScanState.Over)?.let {
            val tracked = results.tracked.filter { it.at.toEpochMilliseconds() >= view.since }.map { it.series.id }
            val coming = results.picked.filter { one -> one.picks.any { !it.hasFailed } }.map { it.series.id }
            ScanState.Over((tracked + coming).toSet().size, results.ready.size, results.toCheck.size)
        }
        emit(Seen(view, over ?: state, results))
    }

    /** Null until it is known. */
    val state: StateFlow<TrackPageState?> = combine(
        seen,
        tracking,
        combine(undoing, answered, passed, ::Triple),
        combine(isHeld, choices.map { it.to }.distinctUntilChanged(), ::Pair),
        readings,
    ) { seen, (atWork, isWorking, tried), (undoing, answered, passed), (isHeld, to), reading ->
        val results = seen?.results ?: return@combine null
        seen.view to TrackNow(
            scan = seen.scan,
            results = results,
            today = Clock.System.now().toLocalDateTime(zone).date,
            undoing = undoing,
            atWork = atWork,
            isWorking = isWorking,
            tried = tried,
            answered = answered,
            passed = passed,
            sources = sourcesOf(results),
            readTo = readTo(results, reading),
            to = to,
            isHeld = isHeld,
        )
    }.conflate().map { it?.let { (view, now) -> stateOf(view, now) } }.flowOn(dispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STAYS_MS), null)

    private suspend fun readTo(results: ScanResults, reading: Any): Map<Long, ReadTo> {
        if (readAt !== reading) readTo.clear()
        readAt = reading
        readTo += app.scans.readTo(results.ready.map { it.series.id } - readTo.keys)
        return readTo.toMap()
    }

    private fun stateOf(view: TrackView, now: TrackNow): TrackPageState {
        val lists = TrackLists(app.logins.own(), zone, app.finder::nameOf)
        val tracked = lists.tracked(now, shown[TrackTab.TRACKED].orEmpty())
        val check = lists.check(now, shown[TrackTab.CHECK].orEmpty())
        val ready = lists.ready(now, shown[TrackTab.READY].orEmpty())
        val notTracked = lists.notTracked(now, shown[TrackTab.NOT_TRACKED].orEmpty())
        // Where he came to pick, that is first
        val first = if (view.door == null) listOf(tracked, ready) else listOf(ready, tracked)
        val all = first + listOf(check, notTracked)
        // One that another scan still has to find again comes back to its place
        shown = all.associate { it.tab to it.items.filterIsInstance<TrackItem.Row>() }
            .mapValues { (tab, rows) ->
                if (tab == TrackTab.CHECK) (shown[tab].orEmpty() + rows).distinctBy { it.series.id } else rows
            }
        val open = (
            now.results.toCheck.map {
                it.series
            } + now.results.ready.map { it.series }
            ).mapTo(HashSet()) { it.id }
        answered.update { all -> all.filterKeys { it in open || it in undoing.value } }
        // There from the start where the scan fills it
        val filled = when {
            now.scan !is ScanState.Running -> null
            view.door != null -> ready
            else -> tracked.takeIf { app.said.trackedOn().isNotEmpty() }
        }
        return TrackPageState(
            view = view,
            scan = now.scan,
            lists = all.filter { it.count > 0 || it === filled },
            isWithoutMangaBaka = !app.said.matchesWithMangaBaka(),
            readyOn = lists.readyOn(now),
            checkOn = lists.checkOn(now),
            to = now.to,
        )
    }

    private suspend fun sourcesOf(results: ScanResults): Map<Long, String> {
        results.notTracked.filter { it.reason == NotTracked.SOURCE_UNREACHED }.forEach {
            val id = it.series.cover.sourceId
            if (id !in sources) sources[id] = sourceName(id)
        }
        return sources.toMap()
    }

    /** The user is about to tap, or looks at what is further down: nothing is to come in over that. */
    fun hold(isHeld: Boolean) {
        this.isHeld.value = isHeld
    }

    // What the user does

    private val left = Channel<List<String>>(Channel.UNLIMITED)

    /** The names of the trackers whose list an undo left as it is. */
    val notChanged: Flow<List<String>> = left.receiveAsFlow()

    fun undo(mangaId: Long) {
        if (mangaId in undoing.value) return
        undoing.update { it + mangaId }
        tried.update { it - mangaId }
        val _ = viewModelScope.launch(dispatcher) {
            try {
                answering?.join()
                answered.update { it + (mangaId to false) }
                val names = scan.undo(mangaId).map(app.finder::nameOf)
                if (names.isNotEmpty()) left.send(names)
            } finally {
                undoing.update { it - mangaId }
            }
        }
    }

    fun tick(row: TrackItem.Row, isTicked: Boolean) = app.choices.tick(row.series.id, isTicked, row.isUnticked)

    /** Those of [tab] with [mangaIds] that aren't settled yet. */
    private fun open(tab: TrackTab, mangaIds: Collection<Long>): List<TrackItem.Row> {
        val ids = mangaIds.toSet() - answered.value.keys
        return state.value?.lists?.find { it.tab == tab }?.items.orEmpty()
            .filterIsInstance<TrackItem.Row>().filter { it.series.id in ids }
    }

    private fun settle(answers: Map<Long, Boolean>) {
        if (isAnswer && answers.values.any { it }) app.said.choseSeries()
        answered.update { it + answers }
        app.choices.settled(answers.keys)
    }

    /** Where those of Ready and Check go from now on. */
    fun setTo(to: TrackTo) = app.choices.setTo(to)

    /**
     * The trackers [manga] may go on from here right now, by their ids, as he had them go [to] then; where he left it out
     * only if he says so [again][isAgain].
     */
    private suspend fun open(manga: Manga, to: TrackTo, isAgain: Boolean): Set<Long> {
        val (off, isPrivate) = to
        val open = app.finder.open(manga, isAgain, isPrivate).values.mapTo(HashSet()) { it.id }
        return open - off - app.auto.pickedOn(manga.id)
    }

    private suspend fun isPrivate(manga: Manga, to: TrackTo): Boolean = to.isPrivate || app.finder.isPrivate(manga)

    /** Has the ready ones with [mangaIds] tracked, those the button counted. */
    fun trackReady(mangaIds: Collection<Long>) {
        val (off, isPrivate) = choices.value.to
        val on = open(TrackTab.READY, mangaIds).associate { it.series.id to it.on.keys - off }
            .filterValues { it.isNotEmpty() }
        if (on.isEmpty()) return
        settle(on.mapValues { true })
        answer {
            // Ready again
            var putOff: Set<Long> = on.keys
            try {
                putOff = app.trackReady(on, isPrivate)
            } finally {
                answered.update { it - putOff }
            }
        }
    }

    /** Also when he leaves the page, and one after the other. */
    private fun answer(block: suspend () -> Unit) {
        val before = answering
        answering = app.appScope.launch(dispatcher) {
            before?.join()
            block()
        }
    }

    /**
     * The user saw those of Check with [mangaIds]: the ticked ones are tracked, and what he took the tick off isn't what was
     * found. He said nothing of the others: they make room for those he didn't see yet.
     */
    fun answer(mangaIds: Collection<Long>) {
        // One that would go nowhere has no tick to say anything by
        val open = open(TrackTab.CHECK, mangaIds).filter { it.on.isNotEmpty() }
        val (ticks, to) = choices.value
        val answers = open.associate { it.series.id to it.isTicked(choices.value) }
            .filter { (id, isTicked) -> isTicked || ticks[id] == false }
        val over = open.map { it.series.id } - answers.keys
        passed.update { it - over.toSet() + over }
        if (answers.isEmpty()) return
        settle(answers)
        // Its turn may come once he has the next ones go elsewhere
        answer {
            open.filter { it.series.id in answers }.forEach { row ->
                val manga = app.getManga.await(row.series.id) ?: return@forEach
                if (answers.getValue(manga.id)) track(manga, row, to) else app.isNot(manga, row.match!!)
            }
        }
    }

    /** Has [manga] tracked on those of the trackers its [row] named that it may still go on by itself. */
    private suspend fun track(manga: Manga, row: TrackItem.Row, to: TrackTo) {
        // Where he said no he is left alone, and what he did on its own page since holds
        val only = open(manga, to, isAgain = false).filter { it in row.on }
        val isTracked = !app.finder.isTracked(manga) && app.track(
            manga = manga,
            match = row.match!!,
            isPrivate = isPrivate(manga, to),
            only = only,
            isKept = true,
        )
        if (!isTracked) answered.update { it - manga.id }
    }

    private val mutablePicked = MutableStateFlow(emptySet<Long>())

    /** The series he had tracked from here: what goes wrong with those is said here. */
    val picked: StateFlow<Set<Long>> = mutablePicked.asStateFlow()

    /** The search for the entry of [manga], as long as [scope] lives. */
    class Search(val manga: Manga, val list: MatchList, val scope: CoroutineScope)

    private val mutableSearch = MutableStateFlow<Search?>(null)
    val search: StateFlow<Search?> = mutableSearch.asStateFlow()

    fun openSearch(row: TrackItem.Row) {
        val _ = viewModelScope.launch(dispatcher) {
            app.getManga.await(row.series.id)?.let { search(it, (row.say as? Say.Why)?.reason == NotTracked.NO_MATCH) }
        }
    }

    private fun search(manga: Manga, isKnownEmpty: Boolean) = mutableSearch.update { open ->
        open ?: CoroutineScope(viewModelScope.coroutineContext + Job(viewModelScope.coroutineContext[Job])).let {
            Search(manga, MatchList(manga.id, it, app, isKnownEmpty, dispatcher), it)
        }
    }

    fun closeSearch() {
        search.value?.scope?.cancel()
        mutableSearch.value = null
    }

    /**
     * Has the series [mangaId], which he left out, tracked where he did and its ids lead, as far as it may go there;
     * without any he has to look for it.
     */
    fun track(mangaId: Long) {
        val _ = viewModelScope.launch(dispatcher) {
            val manga = app.getManga.await(mangaId)?.takeUnless { app.finder.isHidden(it) } ?: return@launch
            // Once more, or tapped before the app was closed: he lets it in by now
            val before = tried.value[mangaId]
            val to = choices.value.to
            val open = open(manga, to, isAgain = true)
            val on = app.finder.readyAgain(manga).filterValues { before?.contains(it.id) == true }
                .ifEmpty { app.finder.leftOutOf(manga) }
                .ifEmpty { app.finder.ready(manga) }
                .values.map { it.id }.filterTo(LinkedHashSet()) { it in open }
                .ifEmpty { return@launch search(manga, isKnownEmpty = false) }
            app.auto.trackByIds(manga, isPrivate = isPrivate(manga, to), only = on)
            tried.update { it + (mangaId to on) }
        }
    }

    /** As [SeriesTracking.track]. */
    fun track(match: Match, isPrivate: Boolean, onLeft: (List<String>) -> Unit) = closing { mangaId ->
        mutablePicked.update { it + mangaId }
        app.of(mangaId, viewModelScope).track(match, isPrivate, onLeft = onLeft)
    }

    fun noneOfThese() = closing { app.of(it, viewModelScope).noneOfThese() }

    private fun closing(act: (mangaId: Long) -> Unit) {
        val open = search.value ?: return
        closeSearch()
        act(open.manga.id)
    }

    /** Tries once more what was to be tracked from Check, or else has the scan look at the series again. */
    fun retry(mangaId: Long) {
        val _ = viewModelScope.launch(dispatcher) {
            val manga = app.getManga.await(mangaId) ?: return@launch
            if (app.finder.open(manga, isAgain = true).isEmpty()) return@launch
            val isPicked = scan.results.first().picked.any { it.series.id == mangaId }
            if (isPicked) app.auto.retryPicks(mangaId) else scan.retry(mangaId)
        }
    }

    /** Has the last scan's door opened again, or the library scanned. */
    fun start() {
        val last = door.value
        if (last == null) scan.start() else door.value = scan.open(last.scope)
    }

    fun cancel() = scan.cancel()

    fun seen() = scan.seen()

    fun tracker(id: Long): Tracker? = app.finder.tracker(id)

    fun trackersOf(match: Match): List<Tracker> = app.finder.own().filterKeys { it in match.ids }.values.toList()

    private companion object {
        /** Over a turn of the phone, and another page for a moment. */
        const val STAYS_MS = 5_000L
        val BETWEEN_READINGS = 1.seconds
    }
}
