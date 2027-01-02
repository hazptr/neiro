package eu.kanade.domain.chapter.model

import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.ui.manga.ChapterList
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.isLocal

/**
 * Applies the view filters to the list of chapters obtained from the database.
 * @return an observable of the list of chapters filtered and sorted.
 */
fun List<Chapter>.applyFilters(
    manga: Manga,
    downloadedOnly: Boolean,
    downloadManager: DownloadManager,
): List<Chapter> {
    val downloaded = if (manga.isLocal()) {
        mapTo(HashSet()) { it.id }
    } else {
        downloadManager.getDownloadedChapterIds(this, manga)
    }
    val settings = neiro.uploads.SeriesLists.filter.of(manga)
    return neiro.uploads.SeriesChapters.page(manga, this, settings, downloaded, downloadedOnly)
}

/**
 * Applies the view filters to the list of chapters obtained from the database.
 * @return an observable of the list of chapters filtered and sorted.
 */
fun List<ChapterList.Item>.applyFilters(manga: Manga, downloadedOnly: Boolean): Sequence<ChapterList.Item> =
    neiro.uploads.PageRows.of(this, manga, neiro.uploads.SeriesLists.filter.of(manga), downloadedOnly).asSequence()
