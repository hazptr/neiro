package neiro.track

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neiro.names.SearchByName
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker

/**
 * What a search opens with: the tracker with [trackerId], else the first the series isn't on, and what is [selected]
 * already. [isChange]: the series is on that tracker, and gets another entry there.
 */
class SearchStart(
    val trackerId: Long? = null,
    val selected: List<FoundOn> = emptyList(),
    val isChange: Boolean = false,
)

/**
 * The search for the entries of [manga], one tracker after the other: what each found, which entry is selected there, and
 * what goes on the lists with one [track]. [place] is how far the series is read here, null when it isn't started.
 */
@Stable
class EntrySearch internal constructor(
    val manga: Manga,
    val place: Double?,
    val sides: List<Side>,
    first: Side,
    private val start: SearchStart,
    private val ask: AskTracking,
    private val scope: CoroutineScope,
    private val appScope: CoroutineScope,
) {
    /** A tracker, and how the search on it stands. */
    @Stable
    class Side internal constructor(val tracker: Tracker) {
        internal val site: MangaTracker = TrackFinder.trackerOf(tracker.id)!!

        /** What was found on it, null while it is searched. */
        var results: Result<List<TrackSearch>>? by mutableStateOf(null)
            internal set

        /** The entry selected, also after that was taken back, or that there is none; null before anything is known. */
        var found: FoundOn? by mutableStateOf(null)
            internal set

        /** The entry is to be tracked. */
        internal var isOn by mutableStateOf(false)

        /** The entry, or how it is on the user's list, is being asked for. */
        var isAsked by mutableStateOf(false)
            internal set

        /** The entry was selected without the user. */
        var isSuggested by mutableStateOf(false)
            internal set

        internal var isByHand = false
        internal var words: String? = null
        internal var searching: Job? = null
        internal var asking: Job? = null

        /** Whether [entry] is the one selected. */
        fun isSelected(entry: TrackSearch): Boolean = isOn && found?.id == TrackFinder.idOf(site, entry)
    }

    /** The tracker that is searched. */
    var now: Side by mutableStateOf(first)
        private set

    /** What is in the field. */
    var words: String by mutableStateOf(manga.title)

    /** New entries aren't shown to others; trackers that can't do that are left out. */
    var isPrivate: Boolean by mutableStateOf(false)

    val canBePrivate: Boolean = sides.any { it.tracker.supportsPrivateTracking }

    /** The entry the series is on, when that is what's changed. */
    private var current: String? = null

    /** What the entry selected says of the others, while that is asked for. */
    private var matching: Deferred<List<FoundOn>>? = null
    private var isTracked = false

    init {
        sides.forEach { side ->
            side.found = start.selected.find { it.trackerId == side.tracker.id }
            side.isOn = side.found != null
        }
    }

    fun isBlocked(side: Side): Boolean = isPrivate && !side.tracker.supportsPrivateTracking

    fun isMarked(side: Side): Boolean =
        side.isOn && side.found?.isThere == true && !isBlocked(side) && side.found?.id != current

    val canTrack: Boolean get() = sides.any(::isMarked)

    /** Searches [now] for what is in the field. */
    fun search() {
        val words = words.trim()
        if (words.isEmpty()) return
        val side = now
        side.words = words
        side.results = null
        side.searching?.cancel()
        side.searching = scope.launch { search(side, words) }
    }

    private suspend fun search(side: Side, words: String) = coroutineScope {
        val isOwn = words == manga.title.trim()
        // The one known to be it may have another name there
        val known = async(Dispatchers.IO) {
            if (isOwn) ask.entryOf(manga, side.tracker, side.found?.takeIf { it.isThere }?.id) else null
        }
        val found = withContext(Dispatchers.IO) { find(side.tracker, words) }
        val answer = known.await()
        val entry = answer?.entry
        if (!isOwn || (found.isFailure && entry == null)) {
            side.results = found
            return@coroutineScope
        }
        val all = SameSeries.ordered(manga, found.getOrDefault(emptyList()))
        side.results = Result.success(if (entry == null) all else listOf(entry) + (all - entry))
        when {
            start.isChange && current == null -> {
                current = answer?.id
                side.found = answer?.toFoundOn()
                side.isOn = entry != null
            }
            side.found?.isThere == true -> {}
            entry != null -> select(side, entry, isByHand = false)
            else -> SameSeries.byName(manga, all)?.let { select(side, it, isByHand = false) }
        }
    }

    private suspend fun find(tracker: Tracker, words: String): Result<List<TrackSearch>> = try {
        Result.success(SearchByName.tracks(manga, words, tracker::search).distinctBy { it.remote_id })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Mihon's trackers throw errors too, for a status they don't know
        Result.failure(e)
    }

    /** The user picked [entry] on [now]. */
    fun select(entry: TrackSearch) = select(now, entry, isByHand = true)

    private fun select(side: Side, entry: TrackSearch, isByHand: Boolean) {
        val id = TrackFinder.idOf(side.site, entry)
        side.isOn = true
        side.isByHand = isByHand
        side.isSuggested = !isByHand
        if (side.found?.isThere == true && side.found?.id == id) return
        side.found = FoundOn(side.tracker.id, FoundOn.State.THERE, id)
        side.isAsked = true
        side.asking?.cancel()
        side.asking = scope.launch {
            val listed = withContext(Dispatchers.IO) { ask.listedAs(side.tracker, id, entry) }
            side.found = FoundOn(side.tracker.id, FoundOn.State.THERE, id, listed)
            side.isAsked = false
        }
        match(side, id, isByHand)
    }

    /** Looks for the other trackers' entries by the one with [id] on [side], but leaves alone what the user picked. */
    private fun match(side: Side, id: String, isByHand: Boolean) {
        if (!ask.matchesOthers || side.site !in MangaBakaCatalog.TRACKERS) return
        val others = sides.filter {
            it !== side && !it.isByHand && it.site in MangaBakaCatalog.TRACKERS &&
                (isByHand || it.found?.isThere != true)
        }
        if (others.isEmpty()) return
        matching?.cancel()
        others.forEach {
            it.asking?.cancel()
            it.found = null
            it.isAsked = true
        }
        val asked = appScope.async(Dispatchers.IO) { ask.matching(side.site, id, others.map { it.tracker }) }
        matching = asked
        scope.launch {
            others.zip(asked.await()).forEach { (other, on) ->
                // The user, or its own search, was faster
                if (other.found != null) return@forEach
                other.found = on
                other.isOn = on.isThere
                other.isSuggested = false
                other.isAsked = false
            }
        }
    }

    /** A tap on the tracker of [side]: it is searched, and when it is already its entry selected or not. */
    fun tap(side: Side) {
        if (side !== now) {
            now = side
            if (side.words != words.trim()) search()
        } else if (!isBlocked(side)) {
            side.isOn = !side.isOn
        }
    }

    /** Tracks what is selected, and what is still being asked for once it is there. */
    fun track() {
        fun track(found: List<FoundOn>) {
            val picks = found.map {
                AutoTracking.Pick(
                    it.trackerId,
                    it.id,
                    it.listed,
                    isPrivate = isPrivate,
                    isChange = start.isChange,
                    isMatched = it.isMatched,
                )
            }
            ask.track(manga, picks, not = emptySet())
        }
        track(sides.filter(::isMarked).mapNotNull { it.found })
        val asked = matching ?: return
        val late = sides.filter { it.isAsked && it.found == null && !isBlocked(it) }.map { it.tracker.id }
        if (late.isEmpty()) return
        isTracked = true
        appScope.launch {
            asked.await().filter { it.isThere && it.trackerId in late }.ifEmpty { null }?.let(::track)
        }
    }

    /** It was left; what was tracked goes on. */
    internal fun close() {
        if (!isTracked) matching?.cancel()
    }
}

/** Keeps the search of a sheet while the screen is made anew. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class EntrySearchViewModel(private val ask: AskTracking) : ViewModel() {

    var search: EntrySearch? by mutableStateOf(null)
        private set

    private var job: Job? = null

    fun start(mangaId: Long, start: SearchStart) {
        if (job != null) return
        val job = Job(viewModelScope.coroutineContext[Job])
        this.job = job
        val scope = CoroutineScope(viewModelScope.coroutineContext + job)
        scope.launch { search = ask.search(mangaId, start, scope)?.also { it.search() } }
    }

    /** The sheet was shut. */
    fun end() {
        search?.close()
        search = null
        job?.cancel()
        job = null
    }

    override fun onCleared() = end()
}
