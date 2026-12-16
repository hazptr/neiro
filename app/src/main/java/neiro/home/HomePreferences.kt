package neiro.home

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** How the home screen, the library and Browse are laid out. */
@Inject
@SingleIn(AppScope::class)
class HomePreferences(preferenceStore: PreferenceStore) {

    /** The phone layout's tab bar floats as a rounded bar above the bottom edge. */
    val floatingNavBar = preferenceStore.getBoolean("pref_neiro_floating_nav_bar", true)

    /** A horizontal swipe on a tab's content moves to the next or previous tab. */
    val swipeTabs = preferenceStore.getBoolean("pref_neiro_swipe_tabs", true)

    /** The library keeps Mihon's title bar and category tabs instead of the search field and chips. */
    val classicLibrary = preferenceStore.getBoolean("pref_neiro_classic_library", false)

    /** Browse shows Mihon's Sources, Extensions and Migrate tabs instead of Neiro's one list. */
    val classicBrowse = preferenceStore.getBoolean("pref_neiro_classic_browse", false)

    /** The feature tour's steps already shown, by name. App state, so a restore into a new install shows them again. */
    val tourSeen = preferenceStore.getStringSet(Preference.appStateKey("neiro_tour_seen"), emptySet())

    companion object {
        /** For code Mihon calls without a context. */
        val instance: HomePreferences by lazy {
            Injekt.get<Application>().metroGraph<HomeGraph>().homePreferences
        }
    }
}

@ContributesTo(AppScope::class)
interface HomeGraph {
    val homePreferences: HomePreferences
}
