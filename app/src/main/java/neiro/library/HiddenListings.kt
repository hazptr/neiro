package neiro.library

import androidx.paging.PagingData
import androidx.paging.filter
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchItemResult
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.ConcurrentHashMap

/**
 * Leaves the series locked views hide out of a source's lists (Browse, global search), by source and url, until they
 * are unlocked; an unlocked series shows again where it was.
 */
object HiddenListings {

    /**
     * A source's listing ([pages], already cached) without the hidden series, again on each lock change. The loaded
     * pages are filtered again, not fetched.
     */
    fun paging(pages: Flow<PagingData<StateFlow<Manga>>>): Flow<PagingData<StateFlow<Manga>>> =
        combine(pages, HiddenSeries.hiddenKeys) { data, keys ->
            if (keys.isEmpty()) data else data.filter { SeriesKey.of(it.value) !in keys }
        }
}

/**
 * A global search's results ([state]) without the hidden series: [visible] keeps what each source answered and returns
 * what may show; on each lock change every source's answer is filtered again.
 */
class HiddenSearchResults(scope: CoroutineScope, state: MutableStateFlow<SearchViewModel.State>) {
    private val answers = ConcurrentHashMap<Long, List<Manga>>()

    init {
        HiddenSeries.hiddenKeys
            .onEach { keys -> state.update { it.copy(items = refilter(it.items, keys)) } }
            .launchIn(scope)
    }

    /** [titles], what [sourceId] answered, without the series hidden now. */
    suspend fun visible(sourceId: Long, titles: List<Manga>): List<Manga> {
        answers[sourceId] = titles
        return HiddenSeries.awaitListed(titles) { SeriesKey.of(it) }
    }

    private fun refilter(items: Map<Source, SearchItemResult>, keys: Set<SeriesKey>): Map<Source, SearchItemResult> =
        items.mapValues { (source, result) ->
            val answer = answers[source.id]
            if (result is SearchItemResult.Success && answer != null) {
                result.copy(result = HiddenSeries.listed(answer, keys) { SeriesKey.of(it) })
            } else {
                result
            }
        }
}
