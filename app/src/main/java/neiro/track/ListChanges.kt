package neiro.track

import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.Inject
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track
import tachiyomi.i18n.MR
import kotlin.math.abs
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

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

    /** Sets [status] on all trackers that have it. Returns those left as they are, by what there is to say of them. */
    suspend fun setStatus(manga: Manga, status: ListStatus) = onEach(manga) { tracker, link ->
        status.on(tracker)?.let { to -> { tracker.setRemoteStatus(it, to) } }
    }

    /**
     * Scores [manga] with [score] of 10 on all trackers, on each the nearest it has; 0 takes the score away.
     * Returns what [setStatus] does.
     */
    suspend fun setScore(manga: Manga, score: Int) = onEach(manga) { tracker, link ->
        scoreOn(tracker, link, score)?.let { to -> { tracker.setRemoteScore(it, to) } }
    }

    /** Does what [change] gives for a link, if anything, to the entry as it is on the list now. */
    private suspend fun onEach(
        manga: Manga,
        change: (Tracker, Track) -> (suspend (DbTrack) -> Unit)?,
    ): Map<StringResource, List<Long>> = coroutineScope {
        linked(manga).mapNotNull { (tracker, link) ->
            val set = change(tracker, link) ?: return@mapNotNull null
            async { tracker.id to change(tracker, link.toDbTrack(), set) }
        }.awaitAll().mapNotNull { (id, left) -> left?.let { it to id } }.groupBy({ it.first }, { it.second })
    }

    /** A tracker is sent status, place, score and dates together, so what was changed there since goes along. */
    private suspend fun change(tracker: Tracker, entry: DbTrack, set: suspend (DbTrack) -> Unit): StringResource? {
        val isListed = try {
            ListEntry.readList(tracker, entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Mihon's trackers throw errors too, for a status they don't know
            logcat(LogPriority.WARN, e) { "${tracker.name}: the list can't be read, nothing changed" }
            return MR.strings.neiro_tracking_not_answered
        }
        if (!isListed) return MR.strings.neiro_tracking_failed
        // Completed would set the place back to it
        if (entry.total_chapters < entry.last_chapter_read) entry.total_chapters = 0
        set(entry)
        return null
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
