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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.domain.manga.model.toDomainManga
import neiro.preview.TonalRow
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The source's own related titles for the series page's "More like this" row (never the keyword searches, which stay
 * on [RelatedTitlesScreen]): fetched once the screen's first refresh is over, again after a pull to refresh, and
 * empty when the source has no list of its own, the request fails or it finds nothing. The titles are the source's
 * data only, not library entries; [RelatedTitlesScreen] makes them local when it opens.
 */
@Composable
fun rememberSeriesRelated(state: MangaViewModel.State.Success): State<List<Manga>> {
    val source = state.source
    if (!remember(source) { RelatedTitlesSupport.capabilities(source).fromSource }) {
        return remember { NoTitles }
    }
    val viewModel = assistedMetroViewModel<SeriesRelatedViewModel, SeriesRelatedViewModel.Factory> {
        create(mangaId = state.manga.id)
    }
    val manga = state.manga
    val chaptersLoaded = state.chapters.isNotEmpty()
    LaunchedEffect(manga.initialized, chaptersLoaded, state.isRefreshingData) {
        viewModel.update(manga, source, chaptersLoaded, state.isRefreshingData)
    }
    return viewModel.titles.collectAsStateWithLifecycle()
}

private val NoTitles: State<List<Manga>> = object : State<List<Manga>> {
    override val value: List<Manga> = emptyList()
}

/** The row itself, for a non-empty [titles]: up to four covers, "More like this · N", opening the full list. */
@Composable
fun SeriesRelatedRow(mangaId: Long, titles: List<Manga>, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current ?: return
    TonalRow(
        onClick = { navigator.push(RelatedTitlesScreen(mangaId)) },
        leading = { Thumbnails(titles.take(THUMBNAILS)) },
        label = stringResource(MR.strings.related_titles_more_like_this_count, titles.size),
        modifier = modifier,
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

/**
 * The series' related titles for the screen's lifetime, read from [RelatedTitlesCache]. Waits for the screen's own
 * first refresh (details and chapters of a new series), so it never competes with it, and fetches again after a
 * later refresh, which also drops the cached list.
 */
@AssistedInject
class SeriesRelatedViewModel(
    @Assisted private val mangaId: Long,
) : ViewModel() {

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(mangaId: Long): SeriesRelatedViewModel
    }

    private val mutableTitles = MutableStateFlow<List<Manga>>(emptyList())
    val titles: StateFlow<List<Manga>> = mutableTitles.asStateFlow()

    private var initialRefreshOver = false
    private var refreshing = false
    private var job: Job? = null

    /**
     * Called with the screen's state as it changes. The screen refreshes on open when the series has no details or no
     * chapters yet (MangaViewModel's own rule), so before that refresh has run there is nothing to wait for only when
     * both are there.
     */
    fun update(manga: Manga, source: Source, chaptersLoaded: Boolean, isRefreshing: Boolean) {
        if (manga.id != mangaId) return
        val wasRefreshing = refreshing
        refreshing = isRefreshing
        if (!initialRefreshOver) {
            if (isRefreshing || !(wasRefreshing || (manga.initialized && chaptersLoaded))) return
            initialRefreshOver = true
            load(manga, source)
            return
        }
        when {
            isRefreshing && !wasRefreshing -> {
                job?.cancel()
                RelatedTitlesCache.clear(mangaId)
            }
            !isRefreshing && wasRefreshing -> load(manga, source)
        }
    }

    private fun load(manga: Manga, source: Source) {
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            mutableTitles.value = try {
                RelatedTitlesCache.fetch(source, manga).map { it.toDomainManga(source.id) }
            } catch (e: Throwable) {
                // Only the screen closing stops it; a cancellation from inside the extension is a failure
                currentCoroutineContext().ensureActive()
                logcat(LogPriority.WARN, e) { "Related titles failed for ${source.name}" }
                emptyList()
            }
        }
    }
}
