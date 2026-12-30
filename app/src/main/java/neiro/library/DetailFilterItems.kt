package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.icerock.moko.resources.StringResource
import mihon.core.metro.metroGraph
import neiro.preview.appLocale
import neiro.preview.contentRatingLabel
import neiro.preview.languageName
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.i18n.stringResource

/** Their rows in the library's filter sheet, for values the library has more than one of, and those that are on. */
@Composable
fun DetailFilterItems() {
    val context = LocalContext.current
    val filter = remember { context.metroGraph<LibraryControlsGraph>().detailFilter }
    val offer by produceState(DetailFilter.Offer()) { value = filter.offer() }
    val rules by remember { filter.rules }.collectAsState(DetailFilter.Rules())
    val states = rules.states
    val locale = appLocale()
    val (ages, languages) = (offer.values + states.keys).distinct().partition { it is DetailFilter.Value.Ages }

    @Composable
    fun Group(heading: StringResource, values: List<Pair<String, DetailFilter.Value>>) {
        if (values.isEmpty()) return
        HeadingItem(heading)
        values.forEach { (label, value) ->
            TriStateItem(label, states[value] ?: TriState.DISABLED) { filter.set(value, it) }
        }
    }
    Group(
        MR.strings.preview_content_rating,
        ages.filterIsInstance<DetailFilter.Value.Ages>().sortedBy { it.rating }
            .map { stringResource(contentRatingLabel(it.rating)) to it },
    )
    Group(
        MR.strings.preview_original_language,
        languages.filterIsInstance<DetailFilter.Value.Language>()
            .map { languageName(it.tag, locale) to it }.sortedBy { it.first },
    )
}

/** Whether to offer sorting by score: once a series in the library has one. */
@Composable
fun offersScores(): Boolean {
    val context = LocalContext.current
    val offers by produceState(false) {
        value = context.metroGraph<LibraryControlsGraph>().detailFilter.offer().hasScores
    }
    return offers
}
