package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import neiro.data.db.NeiroDb
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.StoredSet
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track

/**
 * Which links MangaBaka gave the id of. A series setting ([SeriesSettings.TRACKERS_MATCHED]) names the tracker and the
 * entry, so one says nothing any more once its link is gone or leads to another entry, however that came about.
 */
@Inject
@SingleIn(AppScope::class)
class MatchedLinks(private val seriesSettings: SeriesSettings, private val db: NeiroDb) {

    /** How many series have such a link. */
    val count: Flow<Int> = combine(db.followed("manga_track", "manga"), seriesSettings.changes()) { _, _ -> }
        .conflate()
        .map {
            // Not before the table has what was set
            seriesSettings.flush()
            read()
        }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    private suspend fun read(): Int = seriesSettings.ofLinked(SeriesSettings.TRACKERS_MATCHED)
        .filter { nameOf(it.trackerId, it.remoteId) in StoredSet.decode(it.value) }
        .distinctBy { it.mangaId }.size

    /** Those of [tracks], the links of [manga], by their trackers' ids. */
    fun among(manga: Manga, tracks: List<Track>): Set<Long> {
        val matched = of(manga)
        return tracks.filter { nameOf(it.trackerId, it.remoteId) in matched }.mapTo(HashSet()) { it.trackerId }
    }

    internal fun add(manga: Manga, trackerId: Long, remoteId: Long) =
        set(manga, without(manga, setOf(trackerId)) + nameOf(trackerId, remoteId))

    internal fun remove(manga: Manga, trackerIds: Set<Long>) {
        if (of(manga).isNotEmpty()) set(manga, without(manga, trackerIds))
    }

    private fun without(manga: Manga, trackerIds: Set<Long>): Set<String> =
        of(manga).filterTo(HashSet()) { it.substringBefore(':').toLongOrNull() !in trackerIds }

    private fun of(manga: Manga): Set<String> = seriesSettings.get(SeriesKey.of(manga), SeriesSettings.TRACKERS_MATCHED)
        ?.let(StoredSet::decode)
        .orEmpty()

    private fun set(manga: Manga, matched: Set<String>) = seriesSettings.set(
        SeriesKey.of(manga),
        SeriesSettings.TRACKERS_MATCHED,
        matched.ifEmpty { null }?.let(StoredSet::encode),
    )

    private fun nameOf(trackerId: Long, remoteId: Long) = "$trackerId:$remoteId"
}
