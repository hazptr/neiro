package neiro.track

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock

/** The page about the scan: what it shows, and what its buttons do. [sourceName] is asked by a source's id. */
internal class TrackPageModel(
    private val scan: LibraryScan,
    private val app: SeriesTrackings,
    private val zone: TimeZone,
    private val sourceName: suspend (Long) -> String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val undoing = MutableStateFlow(emptySet<Long>())
    private val isHeld = MutableStateFlow(false)
    private val sources = HashMap<Long, String>()

    /** The series he had tracked by their ids from here, with the names of those trackers. */
    private val tried = MutableStateFlow(emptyMap<Long, String>())

    /** What he settled in Check until the scan has it so, by whether it is to be tracked. */
    private val answered = MutableStateFlow(emptyMap<Long, Boolean>())
    private var answering: Job? = null

    private val mutableUnticked = MutableStateFlow(emptySet<Long>())

    /** The series in Check that aren't what was found for them. */
    val unticked: StateFlow<Set<Long>> = mutableUnticked.asStateFlow()

    /** The rows of each list as they were shown last. */
    private var shown = emptyMap<TrackTab, List<TrackItem.Row>>()

    private val tracking = combine(
        app.auto.atWork,
        AutoTrackingWorker.isRunning(app.context).withoutGaps(),
        combine(app.auto.failed.changes(), tried) { failed, tried ->
            tried.mapValues { (id, on) -> on.takeIf { "$id" in failed } }
        },
        combine(app.said.trackedOn, app.said.matches) { _, _ -> },
    ) { atWork, isWorking, tried, _ -> Triple(atWork, isWorking, tried) }

    /** Null until it is known. */
    val state: StateFlow<TrackPageState?> = combine(
        scan.state,
        scan.results,
        tracking,
        combine(undoing, answered) { undoing, answered -> undoing to answered },
        isHeld,
    ) { scan, results, (atWork, isWorking, tried), (undoing, answered), isHeld ->
        TrackNow(
            scan = scan,
            results = results,
            today = Clock.System.now().toLocalDateTime(zone).date,
            undoing = undoing,
            atWork = atWork,
            isWorking = isWorking,
            tried = tried,
            answered = answered,
            sources = sourcesOf(results),
            isHeld = isHeld,
        )
    }.conflate().map(::stateOf).flowOn(dispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STAYS_MS), null)

    private fun stateOf(now: TrackNow): TrackPageState {
        val lists = TrackLists(app.finder.own().values.map { it.id }, zone, app.finder::nameOf)
        val tracked = lists.tracked(now, shown[TrackTab.TRACKED].orEmpty())
        val check = lists.check(now, shown[TrackTab.CHECK].orEmpty())
        val notTracked = lists.notTracked(now, shown[TrackTab.NOT_TRACKED].orEmpty())
        val all = listOf(tracked, check, notTracked)
        // One that another scan still has to find again comes back to its place
        shown = all.associate { it.tab to it.items.filterIsInstance<TrackItem.Row>() }
            .mapValues { (tab, rows) ->
                if (tab == TrackTab.CHECK) (shown[tab].orEmpty() + rows).distinctBy { it.series.id } else rows
            }
        val toCheck = now.results.toCheck.mapTo(HashSet()) { it.series.id }
        answered.update { all -> all.filterKeys { it in toCheck || it in undoing.value } }
        // There from the start where the scan fills it
        val fills = now.scan is ScanState.Running && app.said.trackedOn().isNotEmpty()
        return TrackPageState(
            scan = now.scan,
            lists = all.filter { it.count > 0 || (it === tracked && fills) },
            isWithoutMangaBaka = !app.finder.asksCatalog,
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

    fun tick(mangaId: Long, isTicked: Boolean) = mutableUnticked.update { if (isTicked) it - mangaId else it + mangaId }

    /** The user saw those of Check with [mangaIds]: the ticked ones are tracked, the others are none of what was found. */
    fun answer(mangaIds: Collection<Long>) {
        val open = state.value?.lists?.find { it.tab == TrackTab.CHECK }?.items.orEmpty()
            .filterIsInstance<TrackItem.Row>().filter { it.series.id in mangaIds && it.series.id !in answered.value }
        if (open.isEmpty()) return
        val none = unticked.value
        val answers = open.associate { it.series.id to (it.series.id !in none) }
        answered.update { it + answers }
        mutableUnticked.update { it - answers.keys }
        // Also when he leaves the page
        answering = app.appScope.launch(dispatcher) {
            open.forEach { row ->
                val manga = app.getManga.await(row.series.id) ?: return@forEach
                if (answers.getValue(manga.id)) track(manga, row.match!!) else app.noneOfThese(manga)
            }
        }
    }

    private suspend fun track(manga: Manga, match: Match) {
        // Where he said no he is left alone, and what he did on its own page since holds
        val only = app.finder.wanted(manga).values.map { it.id } - app.auto.pickedOn(manga.id)
        val isTracked = !app.finder.isTracked(manga) && app.track(
            manga = manga,
            match = match,
            isPrivate = app.finder.isPrivate(manga),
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

    /** Has the series [mangaId] tracked wherever its ids lead; without any he has to look for it. */
    fun track(mangaId: Long) {
        val _ = viewModelScope.launch(dispatcher) {
            val manga = app.getManga.await(mangaId) ?: return@launch
            val on = app.finder.byIds(manga).ifEmpty { return@launch search(manga, isKnownEmpty = false) }
            app.auto.trackByIds(manga)
            tried.update { all -> all + (mangaId to on.joinToString { it.name }) }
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
            val isPicked = scan.results.first().picked.any { it.series.id == mangaId }
            if (isPicked) app.auto.retryPicks(mangaId) else scan.retry(mangaId)
        }
    }

    fun start() = scan.start()

    fun cancel() = scan.cancel()

    fun seen() = scan.seen()

    fun tracker(id: Long): Tracker? = app.finder.tracker(id)

    fun trackersOf(match: Match): List<Tracker> = app.finder.own().filterKeys { it in match.ids }.values.toList()

    private companion object {
        /** Over a turn of the phone, and another page for a moment. */
        const val STAYS_MS = 5_000L
    }
}
