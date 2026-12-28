package neiro.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.story.ChapterWork
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/** How many downloaded chapters of [all] the chapter filters leave out of [shown]. */
fun <T> hiddenDownloads(all: List<T>, shown: List<T>, id: (T) -> Long, isDownloaded: (T) -> Boolean): Int {
    val shownIds = shown.mapTo(HashSet(), id)
    return all.count { isDownloaded(it) && id(it) !in shownIds }
}

/** How many of [manga]'s chapters [leftOut] of what the series page lists, those of its excluded groups, are downloaded. */
fun excludedDownloads(manga: Manga, leftOut: List<Chapter>): Int = NotOnSource.guarded(0) {
    val downloads = NotOnSource.graph().downloadManager
    leftOut.count { downloads.isChapterDownloaded(it.name, it.scanlator, it.url, manga.title, manga.source) }
}

/**
 * How many downloaded chapters of [manga] (kept ones the source no longer lists included) the active chapter
 * filters and the series' excluded groups hide.
 */
@Composable
internal fun rememberHiddenDownloads(manga: Manga, work: ChapterWork): Int {
    // Excluded groups' chapters never reach the list
    val excluded by produceState(0, manga.id, work.leftOut) {
        value = withContext(Dispatchers.IO) { excludedDownloads(manga, work.leftOut) }
    }
    return work.hiddenDownloads + excluded
}
