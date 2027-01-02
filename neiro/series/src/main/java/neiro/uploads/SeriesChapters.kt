package neiro.uploads

import neiro.chapters.LockedFilter
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.applyFilter

/** How the user has the reader go through a series. */
data class ReadingRules(
    val skipsRead: Boolean = false,
    /** What the filters of the series' page hide. */
    val skipsFiltered: Boolean = false,
    /** Other uploads of a chapter, by [Duplicates]. */
    val skipsDuplicates: Boolean = false,
    val onlyDownloaded: Boolean = false,
)

/**
 * Which chapters of a series there are, and in which order: for its page, and for the reader, whose own wishes are
 * [ReadingRules]. `chapters` are always all but those of the groups the user hid, and `downloaded` the ids of the
 * downloaded ones, which are all of them for a series on the device.
 */
object SeriesChapters {

    /** The rows of the page of [manga] in its order, of what is [listed] by [settings]. */
    fun page(
        manga: Manga,
        chapters: List<Chapter>,
        settings: ChapterListFilter.Settings,
        downloaded: Set<Long>,
        onlyDownloaded: Boolean,
        listed: ChapterListFilter.Listed = ChapterListFilter.list(chapters, settings),
    ): List<Chapter> {
        val filters = Filters(manga, downloaded, onlyDownloaded)
        return LockedFilter.apply(chapters.asSequence().filter { it.id !in listed.hidden }, settings.locked) { it }
            .filter(filters::leave)
            .sortedWith(getChapterSort(manga, chapters))
            .toList()
    }

    /**
     * What next and previous go through in the reader, in reading order. The one [opened] is always among them, also from
     * a hidden group. Without [ReadingRules.skipsDuplicates] another upload of a chapter comes next after it, and a locked
     * chapter isn't left out: the reader says why it doesn't open.
     */
    fun reading(
        manga: Manga,
        chapters: List<Chapter>,
        settings: ChapterListFilter.Settings,
        downloaded: Set<Long>,
        opened: Chapter,
        rules: ReadingRules,
    ): List<Chapter> {
        val all = if (chapters.any { it.id == opened.id }) chapters else chapters + opened
        val listed = ChapterListFilter.apply(all, settings, opened.id) { it }
            .let { if (rules.skipsFiltered) LockedFilter.apply(it, settings.locked, opened.id) else it }
        val filters = if (rules.skipsFiltered) Filters(manga, downloaded) else null
        val left = listed.filter { !(rules.skipsRead && it.read) && filters?.leave(it) != false }
        val isLeft = left.any { it.id == opened.id }
        return (if (isLeft) left else left + opened)
            .sortedWith(readingOrder(manga, all))
            .let { if (rules.skipsDuplicates) Duplicates(all, settings.keptUrls).once(it, opened) else it }
            .filter { !rules.onlyDownloaded || it.id in downloaded || it.id == opened.id }
    }

    /**
     * What the reader downloads ahead, in reading order: the unread ones from the chapter that comes [next] on, or from
     * the start of the series when that one is read. What the reader skips as read or filtered doesn't matter here.
     */
    fun ahead(
        manga: Manga,
        chapters: List<Chapter>,
        settings: ChapterListFilter.Settings,
        next: Chapter,
        skipsDuplicates: Boolean,
    ): List<Chapter> {
        val unread = ChapterListFilter.apply(chapters, settings, next.id) { it }
            .filter { !it.read }
            .sortedWith(readingOrder(manga, chapters))
        val ahead = unread.drop(unread.indexOfFirst { it.id == next.id }.coerceAtLeast(0))
        return if (skipsDuplicates) Duplicates(chapters, settings.keptUrls).once(ahead, next) else ahead
    }

    /** The order of the page of [manga] from the first chapter on; [all] as [getChapterSort] wants them. */
    fun readingOrder(manga: Manga, all: List<Chapter>): (Chapter, Chapter) -> Int =
        getChapterSort(manga, all, sortDescending = false)

    /** Mihon's filters of [manga]; the one for locked chapters is [LockedFilter]. */
    private class Filters(manga: Manga, private val downloaded: Set<Long>, onlyDownloaded: Boolean = false) {
        private val unread = manga.unreadFilter
        private val bookmarked = manga.bookmarkedFilter
        private val stored = when {
            onlyDownloaded || manga.downloadedFilterRaw == Manga.CHAPTER_SHOW_DOWNLOADED -> TriState.ENABLED_IS
            manga.downloadedFilterRaw == Manga.CHAPTER_SHOW_NOT_DOWNLOADED -> TriState.ENABLED_NOT
            else -> TriState.DISABLED
        }

        fun leave(chapter: Chapter): Boolean = applyFilter(unread) { !chapter.read } &&
            applyFilter(bookmarked) { chapter.bookmark } &&
            applyFilter(stored) { chapter.id in downloaded }
    }
}
