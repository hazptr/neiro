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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logcat.LogPriority
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.look.appLook
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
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
internal fun seriesRelatedOf(mangaId: Long): SeriesRelatedViewModel =
    assistedMetroViewModel<SeriesRelatedViewModel, SeriesRelatedViewModel.Factory> { create(mangaId = mangaId) }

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

/**
 * The series' source list for the screen's lifetime, from [RelatedTitlesStore]: the stored list at once and whenever the
 * store replaces it. Fetched once the screen's own first refresh (details and chapters of a new series) is over when
 * nothing is stored, so it never competes with it, and again after each pull to refresh. A failed fetch leaves the
 * stored list showing.
 */
@AssistedInject
class SeriesRelatedViewModel(
    @Assisted private val mangaId: Long,
    private val store: RelatedTitlesStore,
) : ViewModel() {

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(mangaId: Long): SeriesRelatedViewModel
    }

    private val mutableTitles = MutableStateFlow<List<Manga>>(emptyList())

    /** The titles shown: without the series locked views hide. */
    val titles: StateFlow<List<Manga>> = combine(mutableTitles, HiddenSeries.hiddenKeys) { titles, keys ->
        HiddenSeries.listed(titles, keys) { SeriesKey.of(it) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var initialRefreshOver = false
    private var refreshing = false
    private var job: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            store.changes(mangaId).collect {
                try {
                    // Nothing stored (a cleared database): ids shown before may name other titles now
                    mutableTitles.value = store.stored(mangaId).orEmpty()
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    logcat(LogPriority.WARN, e) { "Couldn't read the stored related titles" }
                }
            }
        }
    }

    /**
     * Called with the screen's state as it changes. The screen refreshes on open when the series has no details or no
     * chapters yet (MangaViewModel's own rule), so before that refresh has run there is nothing to wait for only when
     * both are there.
     */
    fun update(manga: Manga, source: Source, chaptersLoaded: Boolean, isRefreshing: Boolean) {
        if (manga.id != mangaId || source is StubSource) return
        val wasRefreshing = refreshing
        refreshing = isRefreshing
        if (!initialRefreshOver) {
            if (isRefreshing || !(wasRefreshing || (manga.initialized && chaptersLoaded))) return
            initialRefreshOver = true
            load(manga, source, afterRefresh = false)
            return
        }
        when {
            isRefreshing && !wasRefreshing -> job?.cancel()
            !isRefreshing && wasRefreshing -> load(manga, source, afterRefresh = true)
        }
    }

    private fun load(manga: Manga, source: Source, afterRefresh: Boolean) {
        job?.cancel()
        job = viewModelScope.launch(Dispatchers.IO) {
            try {
                // The store announces a new list, which shows through the subscription
                if (afterRefresh) {
                    store.refresh(source, manga, keyword = null, afterUpdate = true)
                } else {
                    store.fetchIfMissing(source, manga, keyword = null)
                }
            } catch (e: Throwable) {
                // Only the screen closing stops it; a cancellation from inside the extension is a failure
                currentCoroutineContext().ensureActive()
                logcat(LogPriority.WARN, e) { "Related titles failed for ${source.name}" }
            }
        }
    }
}
