package neiro.story

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import neiro.live.LiveLoaders
import neiro.live.SeriesPlace
import neiro.live.SeriesPlaces
import neiro.place.SeriesStand
import neiro.track.AskTracking
import neiro.track.AutoTracking
import neiro.track.PageTracking
import neiro.track.TrackFinder
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.model.Track
import kotlin.time.Duration.Companion.milliseconds

/**
 * A series on a tracker, or about to be, whose [site] sources may name too: how far it is there, and the score given it,
 * null without one.
 */
@Immutable
data class StoryTrack(
    val trackerId: Long,
    val site: MangaTracker?,
    /** Null for one that isn't on the list yet, which gets that of the app. */
    val status: StringResource?,
    val place: Double?,
    val score: String?,
)

/** Where one series stands and what tracks it, for its page. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class StoryViewModel(
    private val loaders: LiveLoaders,
    private val places: SeriesPlaces,
    private val getTracks: GetTracks,
    private val trackers: TrackerManager,
    private val auto: AutoTracking,
    private val ask: AskTracking,
    private val getManga: GetManga,
    private val chapters: ChapterRepository,
    private val ahead: SeriesAhead,
) : ViewModel() {

    private var place: SeriesPlace? by mutableStateOf(null)

    /** Null until it is known, a few frames. */
    val stand: SeriesStand? get() = place?.stand ?: firstStand
    private var firstStand: SeriesStand? by mutableStateOf(null)

    /** How much of the chapter it is at is read, 0 when that isn't known. */
    val share: Float get() = place?.share ?: 0f

    /** The trackers it is on, in their order in the settings. */
    var tracks: List<StoryTrack> by mutableStateOf(emptyList())
        private set

    /** The trackers it is on. */
    val linked: Set<MangaTracker> by derivedStateOf { tracks.mapNotNullTo(HashSet()) { it.site } }

    var tracking: PageTracking? by mutableStateOf(null)
        private set

    /** Whether [stand], [tracks] and [tracking] are read: they are there from the first frame on, or not at all. */
    var isKnown by mutableStateOf(false)
        private set

    private var isPrepared = false
    private val inputs = MutableStateFlow<ChapterInput?>(null)

    /** The newest there is, null until there is one. */
    var work: ChapterWork? by mutableStateOf(null)
        private set

    init {
        val worker = ChapterWork.Worker { mangaId, ids ->
            ahead.justRead(mangaId)?.all?.takeIf { read -> read.mapTo(HashSet()) { it.id }.containsAll(ids) }
                ?: chapters.getChapterByMangaId(mangaId)
        }
        viewModelScope.launch {
            // What comes in while it works is done next, and only the last of it
            inputs.filterNotNull().map(worker::work).flowOn(Dispatchers.Default).collect { work = it }
        }
    }

    internal fun workOn(input: ChapterInput) {
        inputs.value = input
    }

    /** Works on the first of Mihon's [states] at once: the page would only ask for it a frame later. */
    fun prepare(states: StateFlow<MangaViewModel.State>) {
        if (isPrepared) return
        isPrepared = true
        viewModelScope.launch(Dispatchers.Default) {
            val state = states.filterIsInstance<MangaViewModel.State.Success>().first()
            inputs.compareAndSet(null, ChapterInput.of(loaders.context, state, ahead.of(state.manga.id)?.stand))
        }
    }

    /** Follows the series [id], from the first call on. */
    fun start(id: Long) {
        if (place?.mangaId == id) return
        place?.close()
        place = places.follow(
            mangaId = id,
            scope = viewModelScope,
            width = loaders.context.resources.displayMetrics.widthPixels,
            shows = emptySet(),
        )
        val tracking = PageTracking(id, auto, ask)
        this.tracking = tracking
        val shown = combine(getTracks.subscribe(id), auto.picks(id), ::tracksOf)
        viewModelScope.launch {
            firstStand = ahead.of(id)?.stand
            // The page doesn't wait for the trackers
            withTimeoutOrNull(WAIT) {
                // In one go: between the two the main thread has a page to build
                tracks = withContext(Dispatchers.IO) { shown.first().also { tracking.load() } }
            }
            isKnown = true
            val changes = combine(
                shown.flowOn(Dispatchers.IO),
                auto.start.changes(),
                auto.failed.changes(),
                trackers.loggedInTrackersFlow(),
                getManga.subscribe(id).map { it.favorite }.distinctUntilChanged(),
            ) { tracks, _, _, _, _ -> tracks }
            changes.collect {
                tracks = it
                tracking.check()
            }
        }
    }

    private fun tracksOf(tracks: List<Track>, picks: List<AutoTracking.Pick>): List<StoryTrack> {
        val linked = tracks.associateBy { it.trackerId }
        val picked = picks.filterNot { it.hasFailed }.associateBy { it.trackerId }
        return trackers.loggedInTrackers().mapNotNull { tracker ->
            val track = linked[tracker.id]
            val pick = picked[tracker.id]
            if (track == null && pick == null) return@mapNotNull null
            StoryTrack(
                trackerId = tracker.id,
                site = TrackFinder.trackerOf(tracker.id),
                status = (if (track != null) track.status else pick?.listed?.status)?.let(tracker::getStatus),
                place = if (track != null) track.lastChapterRead else pick?.listed?.place,
                score = if (track != null) {
                    tracker.displayScore(track).takeIf { track.score > 0 }
                } else {
                    pick?.listed?.score
                },
            )
        }
    }

    /** Opens the reader where the series stands. */
    fun read(context: Context) {
        place?.read(context, frame = null)
    }

    private companion object {
        val WAIT = 300.milliseconds
    }
}
