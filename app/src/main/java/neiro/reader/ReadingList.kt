package neiro.reader

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.downloads.DownloadedOnly
import neiro.uploads.ReadingRules
import neiro.uploads.SeriesChapters
import neiro.uploads.SeriesListFilter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga

/** What the reader goes through in a series: gathers what decides it, which [SeriesChapters] goes by. */
@Inject
class ReadingList(
    private val preferences: ReaderPreferences,
    private val lists: SeriesListFilter,
    private val downloadedOnly: DownloadedOnly,
    private val chapters: ChapterRepository,
) {
    /** The chapters that next and previous go through in [manga] with its chapter [openedId] open, which is one of them. */
    suspend fun of(manga: Manga, openedId: Long): List<Chapter> = withContext(Dispatchers.IO) {
        val listed = chapters.getChapterByMangaId(manga.id, applyScanlatorFilter = true)
        // One of a group the user hid is opened from elsewhere
        val opened = listed.find { it.id == openedId }
            ?: chapters.getChapterById(openedId)?.takeIf { it.mangaId == manga.id }
            ?: error("Requested chapter of id $openedId not found in chapter list")
        val skipsFiltered = preferences.skipFiltered.get()
        val downloadedAlone = downloadedOnly.of(manga, listed)
        val asksDownloads = skipsFiltered && manga.downloadedFilterRaw != Manga.SHOW_ALL
        SeriesChapters.reading(
            manga = manga,
            chapters = listed,
            settings = lists.of(manga),
            downloaded = downloadedAlone ?: if (asksDownloads) downloadedOnly.stored(manga, listed) else emptySet(),
            opened = opened,
            rules = ReadingRules(
                skipsRead = preferences.skipRead.get(),
                skipsFiltered = skipsFiltered,
                skipsDuplicates = preferences.skipDupe.get(),
                onlyDownloaded = downloadedAlone != null,
            ),
        )
    }

    /** The first [amount] chapters to download ahead in [manga], from the one that comes [next] on. */
    suspend fun ahead(manga: Manga, next: Chapter, amount: Int): List<Chapter> = withContext(Dispatchers.IO) {
        SeriesChapters.ahead(
            manga = manga,
            chapters = chapters.getChapterByMangaId(manga.id, applyScanlatorFilter = true),
            settings = lists.of(manga),
            next = next,
            skipsDuplicates = preferences.skipDupe.get(),
        ).take(amount)
    }
}
