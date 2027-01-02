package neiro.reader

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.downloads.DownloadedOnly
import neiro.uploads.Duplicates
import neiro.uploads.ReadingRules
import neiro.uploads.SeriesChapters
import neiro.uploads.SeriesListFilter
import tachiyomi.core.common.util.system.logcat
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
        val downloadedAlone = downloadedOnly.of(manga, listed)
        SeriesChapters.reading(
            manga = manga,
            chapters = listed,
            settings = lists.of(manga),
            // Asked in any case: it waits for the downloads, by which the list chooses between uploads
            downloaded = downloadedAlone ?: downloadedOnly.stored(manga, listed),
            opened = opened,
            rules = ReadingRules(
                skipsRead = preferences.skipRead.get(),
                skipsFiltered = preferences.skipFiltered.get(),
                skipsDuplicates = preferences.skipDupe.get(),
                onlyDownloaded = downloadedAlone != null,
            ),
        )
    }

    /** The first [amount] chapters to download ahead in [manga], from the one that comes [next] on. */
    suspend fun ahead(manga: Manga, next: Chapter, amount: Int): List<Chapter> = orNone {
        SeriesChapters.ahead(
            manga = manga,
            chapters = chapters.getChapterByMangaId(manga.id, applyScanlatorFilter = true),
            settings = lists.of(manga),
            next = next,
            skipsDuplicates = preferences.skipDupe.get(),
        ).take(amount)
    }

    /** The other uploads of [chapter] in [manga], also of groups the user hid, which are read and deleted along with it. */
    suspend fun duplicates(manga: Manga, chapter: Chapter): List<Chapter> = orNone {
        Duplicates(chapters.getChapterByMangaId(manga.id), lists.of(manga).keptUrls).others(chapter)
    }

    /** For what goes on beside reading, which a database that can't be read mustn't end. */
    private suspend fun orNone(read: suspend () -> List<Chapter>): List<Chapter> = withContext(Dispatchers.IO) {
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "The reader can't read the chapters" }
            emptyList()
        }
    }
}
