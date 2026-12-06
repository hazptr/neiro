package neiro.related

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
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
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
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
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * "More like this" on the series page: the source's own related titles (never the keyword searches, which stay on
 * [RelatedTitlesScreen]), fetched once per series screen after its chapters have loaded. Nothing at all when the source
 * has no list of its own, the request fails or it finds nothing.
 */
@Composable
fun SeriesRelatedRow(state: MangaViewModel.State.Success) {
    val source = state.source
    if (!remember(source) { RelatedTitlesSupport.capabilities(source).fromSource }) return
    val navigator = LocalNavigator.current ?: return
    val viewModel = assistedMetroViewModel<SeriesRelatedViewModel, SeriesRelatedViewModel.Factory> {
        create(mangaId = state.manga.id)
    }
    // After the chapters: a series opened from the catalogue first fetches its details and chapters
    val ready = !state.isRefreshingData && (state.chapters.isNotEmpty() || !state.isFromSource)
    LaunchedEffect(ready) { if (ready) viewModel.load(state.manga, source) }
    val related by viewModel.state.collectAsStateWithLifecycle()
    val titles = when (val current = related) {
        SeriesRelatedViewModel.Result.Loading -> null
        is SeriesRelatedViewModel.Result.Titles -> current.titles.ifEmpty { return }
        SeriesRelatedViewModel.Result.None -> return
    }

    val label = stringResource(MR.strings.related_titles_more_like_this)
    TonalRow(
        onClick = { navigator.push(RelatedTitlesScreen(state.manga.id)) },
        leading = { Thumbnails(titles?.take(THUMBNAILS)) },
        label = titles?.let { "$label · ${it.size}" } ?: label,
    )
}

/** Up to four covers, overlapping, each ringed in the row's colour; blank ones while the list loads. */
@Composable
private fun Thumbnails(titles: List<Manga>?) {
    val context = LocalContext.current
    val ring = MaterialTheme.colorScheme.surfaceContainer
    val placeholder = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(horizontalArrangement = Arrangement.spacedBy(-THUMB_OVERLAP)) {
        val count = titles?.size ?: THUMBNAILS
        repeat(count) { index ->
            val manga = titles?.get(index)
            val modifier = Modifier
                .size(THUMB_WIDTH + RING * 2, THUMB_HEIGHT + RING * 2)
                .border(RING, ring, THUMB_SHAPE)
                .padding(RING)
                .clip(THUMB_SHAPE)
            if (manga == null) {
                Box(modifier.background(placeholder))
            } else {
                MangaCover.Book(
                    data = remember(manga) { ImageRequest.Builder(context).data(manga).crossfade(true).build() },
                    modifier = modifier,
                    shape = THUMB_SHAPE,
                )
            }
        }
    }
}

private val THUMB_WIDTH = 26.dp
private val THUMB_HEIGHT = 38.dp
private val THUMB_OVERLAP = 6.dp
private val RING = 2.dp
private val THUMB_SHAPE = RoundedCornerShape(4.dp)
private const val THUMBNAILS = 4

/** Holds the series' related titles for the screen's lifetime, so scrolling and recomposition never refetch. */
@AssistedInject
class SeriesRelatedViewModel(
    @Assisted private val mangaId: Long,
    private val networkToLocalManga: NetworkToLocalManga,
) : ViewModel() {

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(mangaId: Long): SeriesRelatedViewModel
    }

    private val mutableState = MutableStateFlow<Result>(Result.Loading)
    val state: StateFlow<Result> = mutableState.asStateFlow()
    private var started = false

    /** One request for the screen's lifetime; later calls do nothing. */
    fun load(manga: Manga, source: Source) {
        if (started || manga.id != mangaId) return
        started = true
        viewModelScope.launch(Dispatchers.IO) {
            mutableState.value = try {
                val found = RelatedTitlesSupport.fetchFromSource(source, manga.toSManga())
                    .map { it.toDomainManga(source.id) }
                    .distinctBy { it.url }
                    .filter { it.url != manga.url }
                Result.Titles(networkToLocalManga(found))
            } catch (e: Throwable) {
                // Only the screen closing stops it; a cancellation from inside the extension is a failure
                currentCoroutineContext().ensureActive()
                logcat(LogPriority.WARN, e) { "Related titles failed for ${source.name}" }
                Result.None
            }
        }
    }

    sealed interface Result {
        data object Loading : Result

        @Immutable
        data class Titles(val titles: List<Manga>) : Result

        data object None : Result
    }
}
