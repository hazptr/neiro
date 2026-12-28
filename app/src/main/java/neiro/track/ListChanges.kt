package neiro.track

import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.Inject
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track
import tachiyomi.i18n.MR
import kotlin.math.abs

/** Where a series can stand on a user's lists; each tracker has its own [words] for it. */
enum class ListStatus(val label: StringResource, private vararg val words: StringResource) {
    READING(MR.strings.reading, MR.strings.reading_list),
    COMPLETED(MR.strings.completed, MR.strings.complete_list, MR.strings.neiro_animeplanet_read),
    ON_HOLD(MR.strings.on_hold, MR.strings.on_hold_list, MR.strings.paused, MR.strings.neiro_animeplanet_stalled),
    DROPPED(MR.strings.dropped, MR.strings.unfinished_list),
    PLAN_TO_READ(MR.strings.plan_to_read, MR.strings.wish_list, MR.strings.neiro_animeplanet_want_to_read),
    REREADING(MR.strings.repeating),
    ;

    /** What [tracker] calls it in its own numbers, null when it has no such thing. */
    internal fun on(tracker: Tracker): Long? =
        tracker.getStatusList().find { status -> tracker.getStatus(status)?.let { it == label || it in words } == true }

    companion object {
        /** What a tracker's word [status] means, null for one that only it has. */
        fun of(status: StringResource?): ListStatus? = entries.find { status == it.label || status in it.words }
    }
}

/** Changes how a series is on all of its trackers' lists at once, as Mihon does it on one. */
@Inject
class ListChanges(private val finder: TrackFinder) {

    /** Those of the trackers [manga] is on that a status can be set on, in the order of [ListStatus]. */
    suspend fun statuses(manga: Manga): List<ListStatus> {
        val trackers = linked(manga).map { it.first }
        return ListStatus.entries.filter { status -> trackers.any { status.on(it) != null } }
    }

    /** Sets [status] on all trackers that have it. */
    suspend fun setStatus(manga: Manga, status: ListStatus) = onEach(manga) { tracker, link ->
        status.on(tracker)?.let { tracker.setRemoteStatus(link.toDbTrack(), it) }
    }

    /** Scores [manga] with [score] of 10 on all trackers, on each the nearest it has; 0 takes the score away. */
    suspend fun setScore(manga: Manga, score: Int) = onEach(manga) { tracker, link ->
        scoreOn(tracker, link, score)?.let { tracker.setRemoteScore(link.toDbTrack(), it) }
    }

    private suspend fun onEach(manga: Manga, change: suspend (Tracker, Track) -> Unit): Unit = coroutineScope {
        val _ = linked(manga).map { (tracker, link) -> async { change(tracker, link) } }.awaitAll()
    }

    private suspend fun linked(manga: Manga): List<Pair<Tracker, Track>> =
        finder.links(manga).mapNotNull { link -> finder.loggedIn(link.trackerId)?.let { it to link } }

    internal companion object {
        /** What [tracker] calls the score nearest to [score] of 10. */
        fun scoreOn(tracker: Tracker, link: Track, score: Int): String? = tracker.getScoreList()
            .withIndex()
            .map { (at, name) -> name to tracker.get10PointScore(link.copy(score = tracker.indexToScore(at))) }
            // No score isn't the nearest to a low one
            .filter { (_, points) -> (points > 0) == (score > 0) }
            .minByOrNull { (_, points) -> abs(points - score) }
            ?.first
    }
}
