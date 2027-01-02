package neiro.story

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import neiro.chapters.ChapterSettings
import neiro.live.LiveLoaders
import neiro.live.SeriesPlace
import neiro.live.SeriesPlaces
import neiro.place.ReadOnList
import neiro.place.SeriesStand
import neiro.track.AutoTracking
import neiro.track.PageTracking
import neiro.track.SeriesTrackings
import neiro.track.SeriesTracks
import neiro.track.TrackFinder
import neiro.uploads.PickUpload
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.interactor.GetTracks
import kotlin.time.Duration.Companion.milliseconds

/** Where one series stands and what tracks it, for its page. */
@Inject
class StoryViewModel(
    private val loaders: LiveLoaders,
    private val places: SeriesPlaces,
    private val getTracks: GetTracks,
    private val trackers: TrackerManager,
    private val shownTracks: SeriesTracks,
    private val auto: AutoTracking,
    private val finder: TrackFinder,
    private val trackings: SeriesTrackings,
    private val chapters: ChapterRepository,
    private val ahead: SeriesAhead,
    private val furtherOnList: FurtherOnList,
    internal val chapterSettings: ChapterSettings,
    internal val pickUpload: PickUpload,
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
        internal set

    /** Whether it can be on one of the user's trackers. */
    var canTrack by mutableStateOf(false)
        private set

    /** The list that has it read further than it is here. */
    var onList: ReadOnList? by mutableStateOf(null)
        internal set

    /** Whether [stand] and [tracks] are read: they are there from the first frame on, or not at all. */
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
            inputs.compareAndSet(
                null,
                ChapterInput.of(loaders.context, chapterSettings, state, ahead.of(state.manga.id)?.stand),
            )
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
        tracking?.close()
        tracking = PageTracking(trackings.of(id, viewModelScope), trackers, viewModelScope)
        val shown = combine(getTracks.subscribe(id), auto.picks(id), shownTracks::of)
        viewModelScope.launch {
            firstStand = ahead.of(id)?.stand
            // The page doesn't wait for the trackers
            withTimeoutOrNull(WAIT) {
                // In one go: between the two the main thread has a page to build
                val (read, canTrack) = withContext(Dispatchers.IO) { shown.first() to finder.own().isNotEmpty() }
                tracks = read
                this@StoryViewModel.canTrack = canTrack
            }
            isKnown = true
            launch { furtherOnList.of(id, snapshotFlow { stand }.filterNotNull()).collect { onList = it } }
            shown.flowOn(Dispatchers.IO).collect { tracks = it }
        }
    }

    override fun onCleared() {
        tracking?.close()
    }

    /** Opens the reader where the series stands. */
    fun read(context: Context) {
        place?.read(context)
    }

    /** What [markOnList] is at, until its Undo is gone. */
    private var marking: ReadOnList? = null

    /** Marks what [onList] has as read, and says so with Undo on [bar]. Once, however often it's tapped. */
    fun markOnList(bar: SnackbarHostState) {
        val read = onList?.takeIf { it != marking } ?: return
        marking = read
        viewModelScope.launch {
            furtherOnList.mark(read, bar)
            if (marking == read) marking = null
        }
    }

    fun waveOffList() {
        val id = place?.mangaId ?: return
        val read = onList ?: return
        viewModelScope.launch { furtherOnList.waveOff(id, read) }
    }

    /** What [manga] has is the default from now on ([ChapterSettings.setAsDefault]), and [onDone] says so on the page. */
    fun setAsDefault(manga: Manga, applyToExisting: Boolean, onDone: suspend () -> Unit) {
        viewModelScope.launch {
            chapterSettings.setAsDefault(manga, applyToExisting)
            onDone()
        }
    }

    private companion object {
        val WAIT = 300.milliseconds
    }
}
