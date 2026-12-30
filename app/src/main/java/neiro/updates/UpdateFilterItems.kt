package neiro.updates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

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
