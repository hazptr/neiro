package neiro.browse

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.compose.LazyPagingItems
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.flow.StateFlow
import neiro.live.LiveLoaders
import neiro.live.LiveSeries
import neiro.live.LiveSeriesDeck
import tachiyomi.domain.manga.model.Manga

/** The preview over a source's list: whether it's open, on which series, and the [LiveSeriesDeck] that loads them. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class BrowsePreviewViewModel(
    loaders: LiveLoaders,
    private val preferences: BrowsePreferences,
) : ViewModel() {

    /** The source's list, the one the grid shows. */
    var list by mutableStateOf<LazyPagingItems<StateFlow<Manga>>?>(null)
        private set

    /** The source [list] is from. */
    var source: Source? = null

    var isOpen by mutableStateOf(false)
        private set

    /** Counts the times it was opened. */
    var opened by mutableIntStateOf(0)
        private set

    /** The series on screen, or the last one that was. */
    var shownId: Long? = null
        private set

    private val deck = LiveSeriesDeck(viewModelScope, loaders)

    fun bind(items: LazyPagingItems<StateFlow<Manga>>): LazyPagingItems<StateFlow<Manga>> {
        if (list !== items) list = items
        return items
    }

    /** Opens the preview at [manga]; false when a tap goes to the series page. */
    fun open(manga: Manga): Boolean {
        if (!preferences.tapPreviews.get() || indexOf(manga.id) == null) return false
        shownId = manga.id
        opened++
        isOpen = true
        return true
    }

    fun close() {
        isOpen = false
        deck.stop()
    }

    fun indexOf(mangaId: Long): Int? {
        val items = list?.itemSnapshotList ?: return null
        return items.indexOfFirst { it?.value?.id == mangaId }.takeIf { it >= 0 }
    }

    fun series(manga: Manga): LiveSeries = deck.series(manga.id, source!!)

    /** [manga] is on screen, and [next] beside it. */
    fun show(manga: Manga, next: Manga?) {
        if (!isOpen) return
        shownId = manga.id
        deck.show(manga.id to source!!, next?.let { it.id to source!! })
    }

    fun onReading(series: LiveSeries) = deck.onReading(series)

    override fun onCleared() = deck.stop()
}
