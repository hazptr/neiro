package neiro.updates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.ui.library.LibraryItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import neiro.library.DetailFilter
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.getEnum
import tachiyomi.domain.manga.model.applyFilter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** The library's filters for series whose latest library update failed or skipped them, and with them [DetailFilter]'s. */
@Inject
@SingleIn(AppScope::class)
class UpdateFilter(
    preferenceStore: PreferenceStore,
    private val store: UpdateStore,
    private val details: DetailFilter,
) {

    val failed: Preference<TriState> =
        preferenceStore.getEnum("pref_neiro_filter_update_failed", TriState.DISABLED)

    val skipped: Preference<TriState> =
        preferenceStore.getEnum("pref_neiro_filter_update_skipped", TriState.DISABLED)

    /** The filters as set, with the series they are about. */
    data class Rules(
        val failed: TriState = TriState.DISABLED,
        val skipped: TriState = TriState.DISABLED,
        val failedIds: Set<Long> = emptySet(),
        val skippedIds: Set<Long> = emptySet(),
        val details: DetailFilter.Rules = DetailFilter.Rules(),
    ) {
        fun apply(items: List<LibraryItem>): List<LibraryItem> =
            items.filter { shows(it.id) && details.shows(it.libraryManga.manga) }

        /** The filters alone, without what an update changes. */
        val asked: Rules get() = copy(failedIds = emptySet(), skippedIds = emptySet())

        fun shows(mangaId: Long): Boolean =
            applyFilter(failed) { mangaId in failedIds } && applyFilter(skipped) { mangaId in skippedIds }
    }

    /** [flow]'s values with the rules now, again on each change of either; reads no results while both are off. */
    fun <T> with(flow: Flow<T>): Flow<Pair<T, Rules>> =
        combine(flow, rules(), details.rules) { value, rules, details -> value to rules.copy(details = details) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun rules(): Flow<Rules> = combine(failed.changes(), skipped.changes(), ::Pair)
        .flatMapLatest { (failed, skipped) ->
            if (failed == TriState.DISABLED && skipped == TriState.DISABLED) {
                flowOf(Rules())
            } else {
                store.observe { store.problemIds() }.map { ids ->
                    Rules(failed, skipped, ids[SeriesStatus.Failed].orEmpty(), ids[SeriesStatus.Skipped].orEmpty())
                }
            }
        }

    /** Whether any library filter is on: [others], or one of these. */
    fun orActive(others: Flow<Boolean>): Flow<Boolean> =
        combine(others, failed.changes(), skipped.changes(), details.rules) { on, failed, skipped, details ->
            on || details.states.isNotEmpty() || failed != TriState.DISABLED || skipped != TriState.DISABLED
        }
}

/** The filters' rows, for the library's filter sheet. */
@Composable
fun UpdateFilterItems() {
    val filter = remember { updatesGraph().updateFilter }
    val failed by filter.failed.collectAsState()
    val skipped by filter.skipped.collectAsState()
    TriStateItem(
        label = stringResource(MR.strings.neiro_updates_filter_failed),
        state = failed,
        onClick = { filter.failed.set(it) },
    )
    TriStateItem(
        label = stringResource(MR.strings.neiro_updates_filter_skipped),
        state = skipped,
        onClick = { filter.skipped.set(it) },
    )
}
