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
import tachiyomi.domain.manga.model.Manga

/** How many downloaded chapters of [all] the chapter filters leave out of [shown]. */
fun <T> hiddenDownloads(all: List<T>, shown: List<T>, id: (T) -> Long, isDownloaded: (T) -> Boolean): Int {
    val shownIds = shown.mapTo(HashSet(), id)
    return all.count { isDownloaded(it) && id(it) !in shownIds }
}

/**
 * How many of [manga]'s chapters outside [shown] (chapter ids: what the series page lists, which leaves out the
 * series' excluded and blocked groups) are downloaded.
 */
suspend fun excludedDownloads(manga: Manga, shown: Set<Long>): Int = NotOnSource.guarded(0) {
    val graph = NotOnSource.graph()
    graph.chapterRepository.getChapterByMangaId(manga.id, applyScanlatorFilter = false).count { chapter ->
        chapter.id !in shown &&
            graph.downloadManager.isChapterDownloaded(
                chapter.name,
                chapter.scanlator,
                chapter.url,
                manga.title,
                manga.source,
            )
    }
}

/**
 * How many downloaded chapters of [manga] (kept ones the source no longer lists included) the active chapter
 * filters and the series' excluded groups hide.
 */
@Composable
internal fun rememberHiddenDownloads(manga: Manga, work: ChapterWork): Int {
    // Excluded groups' chapters never reach the list
    val excluded by produceState(0, manga.id, work.ids) {
        value = withContext(Dispatchers.IO) { excludedDownloads(manga, work.ids) }
    }
    return work.hiddenDownloads + excluded
}
