package neiro.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import mihon.core.metro.metroGraph
import neiro.browse.BrowseGraph
import neiro.browse.BrowsePreferences
import neiro.extension.AutoUpdateGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The Neiro settings row for [BrowsePreferences.liveTitleSearch]. */
@Composable
internal fun liveTitleSearchPreference(): Preference.PreferenceItem.SwitchPreference {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<BrowseGraph>().browsePreferences }
    return Preference.PreferenceItem.SwitchPreference(
        preference = preferences.liveTitleSearch,
        title = stringResource(MR.strings.neiro_browse_live_title_search),
    )
}

/** The switch on the Neiro settings screen. */
@Composable
internal fun autoUpdatePreference(): Preference.PreferenceItem.SwitchPreference {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<AutoUpdateGraph>().autoUpdatePreferences }
    return Preference.PreferenceItem.SwitchPreference(
        preference = preferences.enabled,
        title = stringResource(MR.strings.neiro_browse_auto_update),
    )
}
