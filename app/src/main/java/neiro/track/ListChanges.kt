package neiro.track

import android.app.Application
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.Inject
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.network.CheckNeeded
import neiro.network.FailedAnswers
import neiro.network.NetworkErrors
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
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

        /** Those that leave the chapters as they are: a second reading counts its own. */
        internal val KEEPS_PLACE = setOf(READING, COMPLETED, ON_HOLD, DROPPED)
    }
}

/** Changes how a series is on all of its trackers' lists at once, as Mihon does it on one. */
@Inject
class ListChanges(private val finder: TrackFinder, private val getChapters: GetChaptersByMangaId) {

    /** Those of the trackers [manga] is on that a status can be set on, in the order of [ListStatus]. */
    suspend fun statuses(manga: Manga): List<ListStatus> {
        val trackers = linked(manga).map { it.first }
        return ListStatus.entries.filter { status -> trackers.any { status.on(it) != null } }
    }

    /**
     * Sets [status] on all trackers that have it. Returns those left as they are, by what there is to say of them;
     * [onRefused] gets the id of one that said why itself, and its words.
     */
    suspend fun setStatus(manga: Manga, status: ListStatus, onRefused: (Long, String) -> Unit = { _, _ -> }) =
        onEach(manga, onRefused) { tracker, _ ->
            status.on(tracker)?.let { to ->
                {
                    catchUp(manga.id, it, status)
                    tracker.setRemoteStatus(it, to)
                }
            }
        }

    /**
     * Brings [entry], as it is on the list, to how far the series [mangaId] is read here if it's behind and [status]
     * keeps that: a status before may have cleared it there.
     */
    private suspend fun catchUp(mangaId: Long, entry: DbTrack, status: ListStatus?) {
        if (status in ListStatus.KEEPS_PLACE) {
            val here = ListEntry.atMost(ListEntry.placeOf(getChapters.await(mangaId)), entry)
            entry.last_chapter_read = maxOf(entry.last_chapter_read, here)
        }
        // Completed would set the place back to it
        if (entry.total_chapters < entry.last_chapter_read) entry.total_chapters = 0
    }

    /** [link] to be sent to [tracker] with [status], in its own numbers, as [setStatus] does it. */
    suspend fun withReadHere(tracker: Tracker, link: Track, status: Long): Track {
        val entry = listed(tracker, link) ?: return link
        catchUp(link.mangaId, entry, ListStatus.of(tracker.getStatus(status)))
        return entry.toDomainTrack(idRequired = false) ?: link
    }

    /**
     * Scores [manga] with [score] of 10 on all trackers, on each the nearest it has; 0 takes the score away.
     * Returns what [setStatus] does.
     */
    suspend fun setScore(manga: Manga, score: Int, onRefused: (Long, String) -> Unit = { _, _ -> }) =
        onEach(manga, onRefused) { tracker, link ->
            scoreOn(tracker, link, score)?.let { to ->
                {
                    if (it.total_chapters < it.last_chapter_read) it.total_chapters = 0
                    tracker.setRemoteScore(it, to)
                }
            }
        }

    /** Does what [change] gives for a link, if anything, to the entry as it is on the list now. */
    private suspend fun onEach(
        manga: Manga,
        onRefused: (Long, String) -> Unit,
        change: (Tracker, Track) -> (suspend (DbTrack) -> Unit)?,
    ): Map<StringResource, List<Long>> = coroutineScope {
        linked(manga).mapNotNull { (tracker, link) ->
            val set = change(tracker, link) ?: return@mapNotNull null
            async { tracker.id to change(tracker, link.toDbTrack(), set) { onRefused(tracker.id, it) } }
        }.awaitAll().mapNotNull { (id, left) -> left?.let { it to id } }.groupBy({ it.first }, { it.second })
    }

    /** A tracker is sent status, place, score and dates together, so what was changed there since goes along. */
    private suspend fun change(
        tracker: Tracker,
        entry: DbTrack,
        set: suspend (DbTrack) -> Unit,
        onRefused: (String) -> Unit,
    ): StringResource? = try {
        if (ListEntry.readList(tracker, entry)) {
            withContext(FailedAnswers.throwing) { set(entry) }
            null
        } else {
            MR.strings.neiro_tracking_failed
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Mihon's trackers throw errors too, for a status they don't know
        logcat(LogPriority.WARN, e) { "${tracker.name}: not changed" }
        when (val refusal = Refusal.of(tracker, e)) {
            null -> when {
                e is CheckNeeded && tracker is AnimePlanet -> {
                    tracker.tellOfCheck()
                    null
                }

                NetworkErrors.isUnreached(e) -> MR.strings.exception_unknown_host

                else -> MR.strings.neiro_tracking_not_changed
            }

            Refusal.LoggedOut -> MR.strings.login_title

            is Refusal.No -> {
                refusal.words?.let(onRefused)
                MR.strings.neiro_tracking_not_changed.takeIf { refusal.words == null }
            }
        }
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

        /** Whether [link] has what [scoreOn] gives for [score]. */
        fun isScoredWith(tracker: Tracker, link: Track, score: Int): Boolean {
            val name = scoreOn(tracker, link, score) ?: return false
            val nearest = link.copy(score = tracker.indexToScore(tracker.getScoreList().indexOf(name)))
            return abs(tracker.get10PointScore(nearest) - tracker.get10PointScore(link)) < SAME
        }

        /** [link] as it is on the list of [tracker] now, null when that can't be read. */
        suspend fun listed(tracker: Tracker, link: Track): DbTrack? {
            // One that links by itself goes by the chapters read there
            if (TrackFinder.trackerOf(tracker.id) == null) return null
            val entry = link.toDbTrack()
            return try {
                entry.takeIf { ListEntry.readList(tracker, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "${tracker.name}: the list can't be read" }
                null
            }
        }

        private const val SAME = 0.01
    }
}

/**
 * [link] as it is on the list of [tracker] now, or as it is known here when that can't be read. For Mihon's own dialog,
 * which sends all of an entry with one thing changed: what is stored may be behind.
 */
suspend fun asListed(tracker: Tracker, link: Track): Track =
    ListChanges.listed(tracker, link)?.toDomainTrack(idRequired = false) ?: link

/** For Mihon's own dialog: [ListChanges.withReadHere]. */
suspend fun withReadHere(tracker: Tracker, link: Track, status: Long): Track =
    Injekt.get<Application>().metroGraph<AutoTrackingGraph>().listChanges.withReadHere(tracker, link, status)
