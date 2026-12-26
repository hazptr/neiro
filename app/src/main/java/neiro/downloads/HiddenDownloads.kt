package neiro.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * How many downloaded chapters of [state]'s series (kept ones the source no longer lists included) the active chapter
 * filters and the series' excluded groups hide.
 */
@Composable
fun rememberHiddenDownloads(state: MangaViewModel.State.Success): Int {
    val filtered = remember(state.chapters, state.processedChapters) {
        // A listed chapter's other uploads are behind its mark
        val others = state.processedChapters.flatMapTo(HashSet()) { item -> item.others.map { it.id } }
        val alone = state.chapters.filterNot { it.id in others }
        hiddenDownloads(alone, state.processedChapters, ChapterList.Item::id, ChapterList.Item::isDownloaded)
    }
    // Excluded groups' chapters never reach the list
    val ids = remember(state.chapters) { state.chapters.mapTo(HashSet()) { it.id } }
    val excluded by produceState(0, state.manga.id, ids) {
        value = withContext(Dispatchers.IO) { excludedDownloads(state.manga, ids) }
    }
    return filtered + excluded
}
