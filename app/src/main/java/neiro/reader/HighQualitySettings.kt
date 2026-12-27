package neiro.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import eu.kanade.presentation.reader.settings.TapZonesItems
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import tachiyomi.presentation.core.util.collectAsState

/** The tap zones of the mode in the high quality reader's sheet: paged modes have theirs and strips have theirs. */
@Composable
internal fun TapZonesOf(preferences: ReaderPreferences, isPaged: Boolean) {
    val zones = if (isPaged) preferences.navigationModePager else preferences.navigationModeWebtoon
    val inverted = if (isPaged) preferences.pagerNavInverted else preferences.webtoonNavInverted
    val selected by zones.collectAsState()
    val invertMode by inverted.collectAsState()
    TapZonesItems(
        selected = selected,
        onSelect = zones::set,
        invertMode = invertMode,
        onSelectInvertMode = inverted::set,
    )
}
