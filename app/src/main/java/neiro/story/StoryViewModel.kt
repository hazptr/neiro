package neiro.story

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neiro.live.LiveLoaders
import neiro.live.SeriesPlace
import neiro.live.SeriesPlaces
import neiro.place.SeriesStand
import neiro.track.AutoTracking
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.interactor.GetTracks

/** A series on a tracker, whose [site] sources may name too, and the score given it, null without one. */
@Immutable
data class StoryTrack(val site: MangaTracker?, val score: String?)

/** Where one series stands and what tracks it, for its page. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class StoryViewModel(
    private val loaders: LiveLoaders,
    private val places: SeriesPlaces,
    private val getTracks: GetTracks,
    private val trackers: TrackerManager,
) : ViewModel() {

    private var place: SeriesPlace? by mutableStateOf(null)

    /** Null until it is known, a few frames. */
    val stand: SeriesStand? get() = place?.stand

    /** How much of the chapter it is at is read, 0 when that isn't known. */
    val share: Float get() = place?.share ?: 0f

    var tracks: List<StoryTrack> by mutableStateOf(emptyList())
        private set

    /** The trackers it is on. */
    val linked: Set<MangaTracker> by derivedStateOf { tracks.mapNotNullTo(HashSet()) { it.site } }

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
        viewModelScope.launch(Dispatchers.IO) {
            getTracks.subscribe(id).collect { all ->
                val shown = all.mapNotNull { track ->
                    val tracker = trackers.get(track.trackerId)?.takeIf { it.isLoggedIn } ?: return@mapNotNull null
                    StoryTrack(
                        site = AutoTracking.trackerOf(track.trackerId),
                        score = tracker.displayScore(track).takeIf { track.score > 0 },
                    )
                }
                withContext(Dispatchers.Main) { tracks = shown }
            }
        }
    }

    /** Opens the reader where the series stands. */
    fun read(context: Context) {
        place?.read(context, frame = null)
    }
}
