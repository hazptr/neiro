package neiro.thumbnails

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.flowOf
import mihon.core.metro.metroGraph
import neiro.library.SeriesKey
import tachiyomi.domain.manga.model.Manga

/** Whether the title's chapters show thumbnails, following both settings. */
@Composable
fun rememberChapterThumbnailsShown(manga: Manga?): Boolean {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<ChapterThumbnailsGraph>().chapterThumbnailPreferences }
    val key = manga?.let(SeriesKey::of)
    val flow = remember(key) { manga?.let(preferences::shownChanges) ?: flowOf(false) }
    val initial = remember(key) { manga != null && preferences.isShown(manga) }
    return flow.collectAsState(initial).value
}
