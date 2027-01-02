package neiro.story

import androidx.compose.material3.SnackbarHostState
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import neiro.place.ListSays
import neiro.place.PlaceReader
import neiro.place.ReadOnList
import neiro.place.SeriesStand
import neiro.track.HiddenFromSites
import neiro.track.Logins
import neiro.track.TrackFinder
import neiro.track.Wishes
import neiro.undo.ReadMarks
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.track.interactor.GetTracks

/** Whether a list of the user's has a series read further than it is here, and what he does about it. */
@Inject
class FurtherOnList(
    private val getManga: GetManga,
    private val getTracks: GetTracks,
    private val finder: TrackFinder,
    private val logins: Logins,
    private val hidden: HiddenFromSites,
    private val wishes: Wishes,
    private val places: PlaceReader,
    private val marks: ReadMarks,
) {
    /** What the lists say of a series, and what he said to that. */
    private data class Said(val lists: List<ListSays>, val wavedOff: Double?)

    /** The list that has the series [mangaId] further, null for none; [stands] tells when it stands elsewhere here. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(mangaId: Long, stands: Flow<SeriesStand>): Flow<ReadOnList?> {
        val said = combine(
            getTracks.subscribe(mangaId),
            logins.changes,
            hidden.changes,
            wishes.changes(),
        ) { _, _, _, _ -> }.mapLatest { said(mangaId) }.distinctUntilChanged()
        return combine(said, stands.distinctUntilChanged()) { said, _ -> said }.mapLatest { (lists, wavedOff) ->
            if (lists.isEmpty()) return@mapLatest null
            getManga.await(mangaId)?.let { places.onLists(it, lists, wavedOff) }
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    /** Only lists he is logged in to, as the others may say something else by now. None where he hides the series. */
    private suspend fun said(mangaId: Long): Said {
        val manga = getManga.await(mangaId)?.takeUnless { hidden.isHidden(it) } ?: return Said(emptyList(), null)
        val links = getTracks.await(mangaId).associateBy { it.trackerId }
        val lists = finder.own().values.mapNotNull { tracker ->
            links[tracker.id]?.let {
                ListSays(tracker.name, it.lastReadChapter, it.lastReadVolume, it.totalChapters)
            }
        }
        return Said(lists, wishes.wavedOff(manga))
    }

    suspend fun mark(read: ReadOnList, bar: SnackbarHostState) = marks.markFromList(bar, read.chapters)

    /** He doesn't want what [read] has: it isn't said again until a list is further than that. */
    suspend fun waveOff(mangaId: Long, read: ReadOnList) {
        getManga.await(mangaId)?.let { wishes.waveOff(it, read.to) }
    }
}
