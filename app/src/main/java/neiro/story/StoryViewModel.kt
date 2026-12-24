package neiro.story

import android.content.Context
import android.graphics.Rect
import androidx.compose.runtime.Immutable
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
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neiro.home.SeriesStand
import neiro.live.LiveLoaders
import neiro.live.LiveSeries
import neiro.live.PlacePage
import neiro.live.PlacePages
import neiro.live.SeriesPlace
import neiro.live.SeriesPlaces
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks

/** A series on a tracker: how far it is there, and the score given it, null without one. */
@Immutable
data class StoryTrack(val name: String, val lastRead: String, val score: String?)

/** Where one series stands and the page it is at, for its page. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class StoryViewModel(
    private val loaders: LiveLoaders,
    private val places: SeriesPlaces,
    private val pages: PlacePages,
    private val sourceManager: SourceManager,
    private val getTracks: GetTracks,
    private val trackers: TrackerManager,
) : ViewModel() {

    private var place: SeriesPlace? by mutableStateOf(null)

    /** Null until it is known, a few frames. */
    val stand: SeriesStand? get() = place?.stand

    val page: PlacePage
        get() = if (asks) PlacePage.Ask else place?.page ?: PlacePage.Loading(asking = false)

    /** Whether [manga], the series, is read page by page. */
    fun isPaged(manga: Manga): Boolean = place?.isPaged ?: loaders.pageByPage.isPaged(manga)

    /** How much of the chapter it is at is read, 0 when that isn't known. */
    val share: Float get() = place?.share ?: 0f

    /** The first chapter's pages, of a series not started. */
    var opening: LiveSeries? by mutableStateOf(null)
        private set

    /** Those would take mobile data the user saves. */
    private var asks by mutableStateOf(false)

    var tracks: List<StoryTrack> by mutableStateOf(emptyList())
        private set

    private var source: Source? = null
    private var manga: Manga? = null

    /** Follows the series [id], from the first call on. */
    fun start(id: Long) {
        if (place?.mangaId == id) return
        place?.close()
        place = places.follow(
            mangaId = id,
            scope = viewModelScope,
            width = loaders.context.resources.displayMetrics.widthPixels,
            shows = setOf(SeriesStand.Kind.MIDDLE, SeriesStand.Kind.UP_TO_DATE),
        ) { manga, stand ->
            source = sourceManager.getOrStub(manga.source)
            this.manga = manga
            opening?.stop()
            opening = null
            asks = false
            if (stand.kind == SeriesStand.Kind.NOT_STARTED) openFirst(stand, asked = false)
        }
        viewModelScope.launch(Dispatchers.IO) {
            getTracks.subscribe(id).collect { all ->
                val shown = all.mapNotNull { track ->
                    val tracker = trackers.get(track.trackerId)?.takeIf { it.isLoggedIn } ?: return@mapNotNull null
                    StoryTrack(
                        name = tracker.name,
                        lastRead = track.lastChapterRead.toString().removeSuffix(".0"),
                        score = tracker.displayScore(track).takeIf { track.score > 0 },
                    )
                }
                withContext(Dispatchers.Main) { tracks = shown }
            }
        }
    }

    /** Loads the page, [asked] for though it takes mobile data. */
    fun load(asked: Boolean) {
        val stand = stand ?: return
        if (stand.kind == SeriesStand.Kind.NOT_STARTED) openFirst(stand, asked) else place?.load(asked)
    }

    private fun openFirst(stand: SeriesStand, asked: Boolean) {
        val id = place?.mangaId ?: return
        val source = source ?: return
        val manga = manga ?: return
        val chapter = stand.chapter ?: return
        asks = !asked && pages.savesData(manga, chapter)
        if (asks) return
        opening = LiveSeries(id, source, loaders, LiveSeries.Start(chapter.id, 0)).also {
            // The list stays at the series' name
            it.placed = true
            it.start(viewModelScope)
        }
    }

    /** Opens the reader where the series stands, from its picture when that is at [frame] in the window. */
    fun read(context: Context, frame: Rect?) {
        val opening = opening
        if (opening?.reached != null) opening.read(context) else place?.read(context, frame)
    }

    override fun onCleared() {
        opening?.stop()
    }
}
