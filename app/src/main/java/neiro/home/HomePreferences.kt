package neiro.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.presentation.more.settings.Preference
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** How the home screen's tabs are laid out. */
@Inject
@SingleIn(AppScope::class)
class HomePreferences(preferenceStore: PreferenceStore) {

    /** The phone layout's tab bar floats as a rounded bar above the bottom edge. */
    val floatingNavBar = preferenceStore.getBoolean("pref_neiro_floating_nav_bar", true)

    /** A horizontal swipe on a tab's content moves to the next or previous tab. */
    val swipeTabs = preferenceStore.getBoolean("pref_neiro_swipe_tabs", true)
}

@ContributesTo(AppScope::class)
interface HomeGraph {
    val homePreferences: HomePreferences
}

/** The Appearance rows: floating tab bar, swipe between tabs. */
@Composable
fun homePreferenceItems(): Array<Preference.PreferenceItem<out Any, out Any>> {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    return arrayOf(
        Preference.PreferenceItem.SwitchPreference(
            preference = preferences.floatingNavBar,
            title = stringResource(MR.strings.neiro_floating_nav_bar),
        ),
        Preference.PreferenceItem.SwitchPreference(
            preference = preferences.swipeTabs,
            title = stringResource(MR.strings.neiro_swipe_tabs),
        ),
    )
}
