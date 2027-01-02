package neiro.downloads

import dev.zacsweers.metro.Inject
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.tachiyomi.data.download.DownloadManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import neiro.place.PlaceReader
import neiro.uploads.ShownUploads
import tachiyomi.domain.chapter.interactor.GetBookmarkedChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.interactor.GetNextChapters
import tachiyomi.domain.manga.model.Manga

/**
 * Downloads chapters of a series picked by [DownloadAction]. The next ones are those from where the series stands on,
 * the chapter Continue opens first; all unread ones are also those before it.
 */
@Inject
class SeriesDownloads(
    private val manager: DownloadManager,
    private val places: PlaceReader,
    private val getNextChapters: GetNextChapters,
    private val getBookmarkedChapters: GetBookmarkedChaptersByMangaId,
    private val shown: ShownUploads,
) {
    /**
     * The unread chapters of [manga] for [amount] next ones, in reading order: from its place, all without one. What its
     * source sells doesn't count, also when the user may go on with it.
     */
    suspend fun unread(manga: Manga, amount: Int?): List<Chapter> = LockedChapters.without(
        if (amount != null) places.ahead(manga) else shown.only(manga.id, getNextChapters.await(manga.id)),
    )

    suspend fun start(manga: Manga, action: DownloadAction) {
        val amount = amount(action)
        val chapters = if (action == DownloadAction.BOOKMARKED_CHAPTERS) {
            getBookmarkedChapters.await(manga.id)
        } else {
            unread(manga, amount)
        }
        val queued = manager.getQueuedDownloadsByChapterId()
        val downloaded = manager.getDownloadedChapterIds(chapters, manga)
        val missing = chapters.filter { it.id !in queued && it.id !in downloaded }
        manager.downloadChapters(manga, if (amount != null) missing.take(amount) else missing)
    }

    /**
     * Hands the chapters of [action] to [download] if it is one for the next ones of [manga], out of the [missing] its
     * page would download; false for the other actions.
     */
    fun startNext(
        scope: CoroutineScope,
        manga: Manga?,
        action: DownloadAction,
        missing: List<Chapter>,
        download: (List<Chapter>) -> Unit,
    ): Boolean {
        val amount = amount(action) ?: return false
        if (manga == null) return true
        val ids = missing.mapTo(HashSet()) { it.id }
        scope.launch {
            val next = unread(manga, amount).filter { it.id in ids }.take(amount)
            if (next.isNotEmpty()) download(next)
        }
        return true
    }

    private companion object {
        /** How many next chapters [action] is for; null for the ones that aren't about those. */
        fun amount(action: DownloadAction): Int? = when (action) {
            DownloadAction.NEXT_1_CHAPTER -> 1
            DownloadAction.NEXT_5_CHAPTERS -> 5
            DownloadAction.NEXT_10_CHAPTERS -> 10
            DownloadAction.NEXT_25_CHAPTERS -> 25
            DownloadAction.UNREAD_CHAPTERS, DownloadAction.BOOKMARKED_CHAPTERS -> null
        }
    }
}
