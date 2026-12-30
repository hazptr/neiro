package neiro.place

import dev.zacsweers.metro.Inject
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.chapter.model.applyFilters
import eu.kanade.domain.manga.interactor.GetExcludedScanlators
import eu.kanade.tachiyomi.data.download.DownloadManager
import neiro.data.db.NeiroDb
import neiro.downloads.DownloadedOnly
import neiro.home.SavedPages
import neiro.uploads.ChapterCounts
import neiro.uploads.ChapterListFilter
import neiro.uploads.SeriesListFilter
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga

/** Finds where the user is in a series, from the chapters its page lists. */
@Inject
class PlaceReader(
    private val db: NeiroDb,
    private val downloadedOnly: DownloadedOnly,
    private val savedPages: SavedPages,
    private val getChapters: GetChaptersByMangaId,
    private val getExcludedScanlators: GetExcludedScanlators,
    private val basePreferences: BasePreferences,
    private val downloadManager: DownloadManager,
    private val lists: SeriesListFilter,
) {
    /** How many of the chapters [ahead] in [manga] its page lists. */
    fun left(manga: Manga, ahead: List<Chapter>): Int =
        ahead.applyFilters(manga, basePreferences.downloadedOnly.get(), downloadManager).size

    /**
     * The place in [manga]. [open] is the chapter the reader has open, as it is now, with its mark: History and the
     * chapter's progress are written while the reader closes. [read] are its chapters without the groups the reader hid,
     * and all, if they are read already.
     */
    suspend fun of(
        manga: Manga,
        open: Pair<Chapter, ReadMark>? = null,
        read: Pair<List<Chapter>, List<Chapter>>? = null,
    ): Place {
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
        fun now(chapters: List<Chapter>) =
            if (open == null) chapters else chapters.map { if (it.id == open.first.id) open.first else it }

        val all = now(read?.second ?: getChapters.await(manga.id))
        val listed = if (read != null) {
            now(read.first)
        } else if (getExcludedScanlators.await(manga.id).isEmpty()) {
            all
        } else {
            now(getChapters.await(manga.id, applyScanlatorFilter = true))
        }
        val opened = if (open == null) {
            marks
        } else {
            val (same, others) = marks.partition { it.chapterId == open.first.id }
            val mark = open.second
            listOf(
                mark.copy(
                    duration = mark.duration + same.sumOf { it.duration },
                    moved = mark.moved || same.any { it.moved },
                ),
            ) + others
        }
        val settings = lists.counting(manga)
        val counted = ChapterListFilter.counted(listed, settings)
        // The upload last read in, or the one picked for its chapter since
        val last = opened.firstOrNull()
        val picked = last?.let { ChapterListFilter.picked(counted, settings, it.chapterId) }
        val shown = ChapterListFilter.readThrough(counted, settings, keepId = picked?.id ?: last?.chapterId)
            .sortedWith(getChapterSort(manga, sortDescending = false))
        val downloaded = downloadedOnly.of(manga, shown)
        if (last == null || picked == null || picked.id == last.chapterId) {
            return Place.of(shown, all, opened).within(shown, downloaded)
        }
        val isBegun = last.moved || all.any { it.id == last.chapterId && it.lastPageRead > 0 }
        return Place.of(shown, all, listOf(last.copy(chapterId = picked.id, moved = isBegun)) + opened.drop(1))
            .within(shown, downloaded)
    }

    /** How many chapters [manga] has, as the library counts them. */
    suspend fun counts(manga: Manga): ChapterCounts =
        ChapterListFilter.counts(getChapters.await(manga.id, applyScanlatorFilter = true), lists.counting(manga))

    private companion object {
        const val MARKS = 40
    }
}
