package neiro.place

import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.GetExcludedScanlators
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import neiro.data.db.NeiroDb
import neiro.downloads.DownloadedOnly
import neiro.home.SavedPages
import neiro.uploads.ChapterCounts
import neiro.uploads.ChapterListFilter
import neiro.uploads.SeriesListFilter
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Says where the user is in a series: gathers what decides it, which [StandFacts] and [SeriesStand] go by. */
@Inject
class PlaceReader(
    private val db: NeiroDb,
    private val downloadedOnly: DownloadedOnly,
    private val savedPages: SavedPages,
    private val getManga: GetManga,
    private val getChapters: GetChaptersByMangaId,
    private val getExcludedScanlators: GetExcludedScanlators,
    private val lists: SeriesListFilter,
) {
    /**
     * Where the user is in [manga]. [open] is the chapter the reader has open, as it is now, with its mark: History and
     * the chapter's progress are written while the reader closes. [read] are its chapters without the groups the reader
     * hid, and all, if they are read already. A chapter that opens later than [now] is locked.
     */
    suspend fun of(
        manga: Manga,
        open: Pair<Chapter, ReadMark>? = null,
        read: Pair<List<Chapter>, List<Chapter>>? = null,
        now: Instant = Clock.System.now(),
    ): SeriesStand = withContext(Dispatchers.IO) {
        val zone: TimeZone = TimeZoneContext.System.currentTimeZone()
        SeriesStand.of(facts(manga, marks(manga, open?.second), now, open?.first, read), now, zone)
    }

    /** The chapters of [manga] to read next, in reading order, as far as they can be read. */
    suspend fun ahead(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val now = Clock.System.now()
        facts(manga, marks(manga), now).ahead(now)
    }

    /** What [manga] goes on with after its chapter [chapterId], see [StandFacts.after]. */
    suspend fun after(mangaId: Long, chapterId: Long): Chapter? = withContext(Dispatchers.IO) {
        val now = Clock.System.now()
        getManga.await(mangaId)?.let { facts(it, emptyList(), now).after(chapterId, now) }
    }

    /** The same after the chapter read last of all. */
    suspend fun afterLast(): Chapter? = db.queryOne(
        "SELECT manga_id, chapter_id FROM history WHERE read_at > 0 ORDER BY read_at DESC LIMIT 1",
    ) { getLong(0)!! to getLong(1)!! }?.let { (mangaId, chapterId) -> after(mangaId, chapterId) }

    /** Whether one of the [lists] has [manga] read further than it is here, see [ReadOnList.of]. */
    suspend fun onLists(manga: Manga, lists: List<ListSays>, wavedOff: Double?): ReadOnList? =
        withContext(Dispatchers.IO) {
            val now = Clock.System.now()
            ReadOnList.of(lists, facts(manga, marks(manga), now), wavedOff, now)
        }

    /** The chapters round the user's place in the series [mangaId]; null when it's gone. */
    suspend fun near(mangaId: Long): NearChapters? = withContext(Dispatchers.IO) {
        val now = Clock.System.now()
        getManga.await(mangaId)?.let { facts(it, marks(it), now).near(now) }
    }

    /** How many chapters [manga] has, as the library counts them. */
    suspend fun counts(manga: Manga): ChapterCounts =
        ChapterListFilter.counts(getChapters.await(manga.id, applyScanlatorFilter = true), lists.counting(manga))

    /** The History of [manga], newest first, with the mark of the chapter that is [open]. */
    private suspend fun marks(manga: Manga, open: ReadMark? = null): List<ReadMark> {
        // A page is kept only of a chapter that was read in
        val kept = savedPages.of(listOf(manga.id))[manga.id]?.chapterId
        val marks = db.query(
            """
            SELECT chapter_id, read_at, read_duration FROM history
            WHERE manga_id = ? AND read_at > 0 ORDER BY read_at DESC LIMIT $MARKS
            """,
            manga.id,
        ) {
            val chapterId = getLong(0)!!
            ReadMark(chapterId, getLong(1)!!, getLong(2) ?: 0L, moved = chapterId == kept)
        }
        if (open == null) return marks
        val (same, others) = marks.partition { it.chapterId == open.chapterId }
        return listOf(
            open.copy(
                duration = open.duration + same.sumOf { it.duration },
                moved = open.moved || same.any { it.moved },
            ),
        ) + others
    }

    private suspend fun facts(
        manga: Manga,
        marks: List<ReadMark>,
        now: Instant,
        open: Chapter? = null,
        read: Pair<List<Chapter>, List<Chapter>>? = null,
    ): StandFacts {
        fun current(chapters: List<Chapter>) =
            if (open == null) chapters else chapters.map { if (it.id == open.id) open else it }

        val all = current(read?.second ?: getChapters.await(manga.id))
        val listed = if (read != null) {
            current(read.first)
        } else if (getExcludedScanlators.await(manga.id).isEmpty()) {
            all
        } else {
            current(getChapters.await(manga.id, applyScanlatorFilter = true))
        }
        val downloadedAlone = downloadedOnly.of(manga, listed)
        return StandFacts(
            manga = manga,
            listed = listed,
            all = all,
            marks = marks,
            settings = lists.counting(manga),
            downloaded = downloadedAlone ?: storedOf(manga, StandFacts.sold(listed, now)),
            onlyDownloaded = downloadedAlone != null,
        )
    }

    private suspend fun storedOf(manga: Manga, chapters: List<Chapter>): Set<Long> =
        if (chapters.isEmpty()) emptySet() else downloadedOnly.stored(manga, chapters)

    private companion object {
        const val MARKS = 40
    }
}

/** Returns once it is [at], by the device's clock: a delay alone stands still while the device sleeps. */
suspend fun waitUntil(at: Instant) {
    while (true) {
        val left = at - Clock.System.now()
        if (!left.isPositive()) return
        delay(left.coerceAtMost(1.minutes))
    }
}
