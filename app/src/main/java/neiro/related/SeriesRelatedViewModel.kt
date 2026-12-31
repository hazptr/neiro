package neiro.related

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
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
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource

/**
 * The series' source list for the screen's lifetime, from [RelatedTitlesStore]: the stored list at once and whenever the
 * store replaces it. Fetched once the screen's own first refresh (details and chapters of a new series) is over when
 * nothing is stored, so it never competes with it, and again after each pull to refresh. A failed fetch leaves the
 * stored list showing.
 */
@AssistedInject
class SeriesRelatedViewModel(@Assisted private val mangaId: Long, private val store: RelatedTitlesStore) :
    ViewModel() {

    @AssistedFactory
    interface Factory {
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
