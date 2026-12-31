package neiro.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tachiyomi.source.local.isLocal

/** What a search in Browse finds without asking a site. */
@Immutable
internal data class BrowseFound(
    /** The installed ones, pinned first. */
    val yours: List<SourceEntry>,
    val disabled: List<DisabledItem>,
    val stores: StoreMatches,
    /** Of all the stores' matches, listed or not. */
    val offerLanguages: List<String>,
    /** How many sources Mihon's global search covers: the Local source and the shown ones in the chips' languages. */
    val searchable: Int,
    /** What was searched for. */
    val query: String,
) {
    val isInStores: Boolean
        get() = stores.shown.isNotEmpty() || stores.inOtherStores > 0 || stores.inOtherLanguages > 0

    companion object {
        /** Goes over every extension in [state]; [listed] says which of the stores' matches to list. */
        fun of(
            query: String,
            state: BrowseHomeState,
            listed: (List<Extension.Available>) -> StoreMatches,
        ): BrowseFound {
            val matches = rankByName(query, state.allOffers, ::searchNames)
            return BrowseFound(
                yours = pinnedFirst(
                    rankByName(query, state.entries, state::searchNames),
                    state.pinned.map { it.id },
                ),
                disabled = rankByName(query, state.disabled) { listOf(it.extension.name) },
                stores = listed(matches),
                offerLanguages = matches.flatMap { ext -> ext.sources.map { it.lang } }.distinct()
                    .sortedWith(LocaleHelper.comparator),
                searchable = state.sources.count {
                    (it.lang in state.enabledLanguages || it.isLocal()) && it.id !in state.hiddenSources
                },
                query = query,
            )
        }
    }
}

/** Whether [query] starts the name of a source, installed or in the stores. */
internal fun BrowseHomeState.isNamedBy(query: String): Boolean = startsAName(
    query,
    entries.asSequence().flatMap(::searchNames) + offers.asSequence().flatMap { searchNames(it) },
)

/** [work] of [keys], off the main thread: the last keys' until it is done, null before the first. */
@Composable
internal fun <T : Any> worked(vararg keys: Any?, work: () -> T?): T? {
    val latest by rememberUpdatedState(work)
    val done by produceState<T?>(null, *keys) { value = withContext(Dispatchers.Default) { latest() } }
    return done
}
