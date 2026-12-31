package neiro.related

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.request.ImageRequest
import coil3.request.crossfade
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import neiro.look.appLook
import neiro.story.SeriesModels
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The source's own related titles for the series page's "More like this" row (never the keyword searches, which the
 * sheet runs when asked): the stored list right away, fetched once the screen's first refresh is over when nothing is
 * stored, and again after a pull to refresh. Empty when the source has no list of its own, the first request fails or
 * it finds nothing. A series whose extension isn't installed shows what's stored.
 */
@Composable
fun rememberSeriesRelated(state: MangaViewModel.State.Success): State<List<Manga>> {
    val source = state.source
    val viewModel = seriesRelatedOf(state.manga.id)
    val manga = state.manga
    val chaptersLoaded = state.chapters.isNotEmpty()
    LaunchedEffect(manga.initialized, chaptersLoaded, state.isRefreshingData) {
        viewModel.update(manga, source, chaptersLoaded, state.isRefreshingData)
    }
    return viewModel.titles.collectAsStateWithLifecycle()
}

/** Reads the stored list from the first call on. */
@Composable
internal fun seriesRelatedOf(mangaId: Long): SeriesRelatedViewModel {
    val context = LocalContext.current
    return viewModel { SeriesModels.of(context).related(mangaId) }
}

/** The row itself, for a non-empty [titles]: up to four covers, "More like this · N", opening the sheet. */
@Composable
fun SeriesRelatedRow(mangaId: Long, titles: List<Manga>, modifier: Modifier = Modifier) {
    val sheet = rememberRelatedTitlesSheet(mangaId)
    appLook.seriesLink(
        label = stringResource(MR.strings.related_titles_more_like_this_count, titles.size),
        onClick = sheet::open,
        modifier = modifier,
        leading = { Thumbnails(titles.take(THUMBNAILS)) },
    )
}

/** Up to four covers, overlapping, each ringed in the row's colour. */
@Composable
private fun Thumbnails(titles: List<Manga>) {
    val context = LocalContext.current
    val ring = MaterialTheme.colorScheme.surfaceContainer
    Row(horizontalArrangement = Arrangement.spacedBy(-THUMB_OVERLAP)) {
        titles.forEach { manga ->
            MangaCover.Book(
                data = remember(manga) { ImageRequest.Builder(context).data(manga).crossfade(true).build() },
                modifier = Modifier
                    .size(THUMB_WIDTH + RING * 2, THUMB_HEIGHT + RING * 2)
                    .border(RING, ring, THUMB_SHAPE)
                    .padding(RING)
                    .clip(THUMB_SHAPE),
                shape = THUMB_SHAPE,
            )
        }
    }
}

private val THUMB_WIDTH = 26.dp
private val THUMB_HEIGHT = 38.dp
private val THUMB_OVERLAP = 6.dp
private val RING = 2.dp
private val THUMB_SHAPE = RoundedCornerShape(4.dp)
private const val THUMBNAILS = 4
