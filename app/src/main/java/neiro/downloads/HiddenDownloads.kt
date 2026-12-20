package neiro.downloads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.match.UnmatchedChips
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource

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
 * Under the chapter list header: how many downloaded chapters (kept ones the source no longer lists included) the
 * active chapter filters and the series' excluded groups hide ([onClick] opens the filters), and the unmatched
 * downloads a migration brought ([UnmatchedChips], open the Match sheet). [enabled]: not while selecting.
 */
fun downloadNotes(
    list: LazyListScope,
    state: MangaViewModel.State.Success,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    list.item(key = "neiro-hidden-downloads", contentType = "neiro-hidden-downloads") {
        HiddenDownloads(state, enabled, onClick)
    }
    list.item(key = "neiro-unmatched", contentType = "neiro-unmatched") {
        UnmatchedChips(state, enabled)
    }
}

@Composable
private fun HiddenDownloads(state: MangaViewModel.State.Success, enabled: Boolean, onClick: () -> Unit) {
    val filtered = remember(state.chapters, state.processedChapters) {
        hiddenDownloads(state.chapters, state.processedChapters, ChapterList.Item::id, ChapterList.Item::isDownloaded)
    }
    // Excluded groups' chapters never reach the list
    val ids = remember(state.chapters) { state.chapters.mapTo(HashSet()) { it.id } }
    val excluded by produceState(0, state.manga.id, ids) {
        value = withContext(Dispatchers.IO) { excludedDownloads(state.manga, ids) }
    }
    val count = filtered + excluded
    if (count == 0) return
    Text(
        text = pluralStringResource(MR.plurals.neiro_downloads_hidden, count, count),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 4.dp),
    )
}
