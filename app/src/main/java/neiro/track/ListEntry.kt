package neiro.track

import dev.zacsweers.metro.Inject
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.chapters.chapterNumber
import neiro.network.FailedAnswers
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.track.repository.TrackRepository
import kotlin.time.Clock

/**
 * Links a series to a tracker's entry without anyone looking: unlike Mihon's own linking, which sets an entry that is
 * on the user's list to Reading and pushes the chapters read here, it leaves such an entry as it is.
 */
@Inject
class ListEntry(
    private val tracks: TrackRepository,
    private val getChapters: GetChaptersByMangaId,
    private val getHistory: GetHistory,
) {
    /**
     * Links the series [mangaId] to [entry], what [tracker]'s search gave, in place of another one there only when that
     * [isChange]: instead of a private one it is private too. [isListed]: what [readList] said of it, if it was asked
     * already. Returns whether it is new on the user's list, null when nothing had to be done. Throws when anything stays
     * unclear.
     */
    suspend fun link(
        tracker: Tracker,
        entry: Track,
        mangaId: Long,
        isChange: Boolean = false,
        isListed: Boolean? = null,
    ): Boolean? = // Once begun it's finished, or the list has an entry the app doesn't know of
        withContext(NonCancellable + FailedAnswers.throwing) {
            val now = tracks.getTracksByMangaId(mangaId).find { it.trackerId == tracker.id }
            if (now != null && (!isChange || now.remoteId == entry.remote_id)) return@withContext null
            entry.manga_id = mangaId
            val isNew = !(isListed ?: readList(tracker, entry))
            if (isNew && now?.private == true) entry.private = true
            if (isNew) add(tracker, entry, mangaId)
            tracks.upsert(entry.toDomainTrack(idRequired = false)!!)
            isNew
        }

    private suspend fun add(tracker: Tracker, entry: Track, mangaId: Long) {
        val chapters = getChapters.await(mangaId)
        val here = placeOf(chapters)
        val place = atMost(here, entry)
        entry.last_chapter_read = place
        val isStarted = chapters.any { it.read }
        val _ = tracker.bind(entry, hasReadChapters = isStarted)
        if (!isStarted) return
        try {
            // Not every tracker takes these with a new entry
            entry.last_chapter_read = place
            val readDates = getHistory.await(mangaId).mapNotNull { it.readAt }
            entry.started_reading_date = readDates.minOrNull()?.let(tracker::toTrackDate)
            // Read further than it goes says nothing about being through with it
            val isInStep = here.toLong() <= place.toLong()
            if (isInStep && entry.total_chapters > 0 && place.toLong() == entry.total_chapters) {
                entry.finished_reading_date = tracker.toTrackDate(readDates.maxOrNull() ?: Clock.System.now())
            }
            val _ = tracker.update(entry, didReadChapter = isInStep)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // It's on the list, and the next chapter read brings the rest
            logcat(LogPriority.WARN, e) { "${tracker.name}: progress of a new entry not sent" }
        }
    }

    companion object {
        /**
         * Brings [entry] to what the user's list on [tracker] has now, or returns false when it isn't on it. Writes
         * nothing, and throws when the list can't be read.
         */
        suspend fun readList(tracker: Tracker, entry: Track): Boolean = withContext(FailedAnswers.throwing) {
            val isPrivate = entry.private
            // Some leave it as it is given
            entry.private = false
            val listed = tracker.listed(entry)
            if (listed == null) {
                entry.private = isPrivate
                return@withContext false
            }
            entry.copyPersonalFrom(listed)
            entry.library_id = listed.library_id ?: entry.library_id
            if (listed.total_chapters > 0) entry.total_chapters = listed.total_chapters
            if (listed.total_volumes > 0) entry.total_volumes = listed.total_volumes
            true
        }

        /** What of [place] can be sent for [entry]: some trackers refuse more chapters than they know of. */
        fun atMost(place: Double, entry: Track): Double =
            if (entry.total_chapters > 0) minOf(place, entry.total_chapters.toDouble()) else place

        /** How far [chapters] are read, as Mihon counts: up to the first one left out. */
        fun placeOf(chapters: List<Chapter>): Double = placeIn(chapters.map { it.chapterNumber to it.read })

        /** [placeOf] chapters by their numbers, each with whether it is read. */
        fun placeIn(chapters: List<Pair<Double, Boolean>>): Double = chapters
            .filter { (number, _) -> number >= 0 }
            .groupBy({ it.first }, { it.second })
            .toSortedMap()
            .entries
            .takeWhile { (_, read) -> true in read }
            .lastOrNull()?.key ?: 0.0
    }
}
