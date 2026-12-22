package neiro.home

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** How the home screen, the library, Browse and the series page are laid out. */
@Inject
@SingleIn(AppScope::class)
class HomePreferences(preferenceStore: PreferenceStore) {

    /** The phone layout's tab bar floats as a rounded bar above the bottom edge. */
    val floatingNavBar = preferenceStore.getBoolean("pref_neiro_floating_nav_bar", true)

    /** How big the floating tab bar's tabs and icons are. */
    val tabBarSize = preferenceStore.getEnum("pref_neiro_tab_bar_size", TabBarSize.DEFAULT)

    /** The floating tab bar shows the selected tab's name next to its icon, when it fits. */
    val tabBarLabels = preferenceStore.getBoolean("pref_neiro_tab_bar_labels", true)

    /** The home tabs' ids in the user's order, comma-separated ([HomeTabs.id]); empty keeps Mihon's order. */
    val tabOrder = preferenceStore.getString("pref_neiro_tab_order", "")

    /** The ids of the home tabs the user hid ([HomeTabs.id]). */
    val hiddenTabs = preferenceStore.getStringSet("pref_neiro_hidden_tabs", emptySet())

    /** A horizontal swipe on a tab's content moves to the next or previous tab. */
    val swipeTabs = preferenceStore.getBoolean("pref_neiro_swipe_tabs", true)

    /** The library keeps Mihon's title bar and category tabs instead of the search field and chips. */
    val classicLibrary = preferenceStore.getBoolean("pref_neiro_classic_library", false)

    /** On phones, Neiro's library has its search field at the top instead of a Search button by the tab bar. */
    val librarySearchTop = preferenceStore.getBoolean("pref_neiro_library_search_top", false)

    /** The library offers to continue with the next chapter of the series read last. */
    val libraryContinue = preferenceStore.getBoolean("pref_neiro_library_continue", true)

    /** The library's views have an All tile; without it All still shows when opened from a search. */
    val libraryAllTile = preferenceStore.getBoolean("pref_neiro_library_all_tile", true)

    /** The library's views have a tile for the default category, while it has series. */
    val libraryDefaultTile = preferenceStore.getBoolean("pref_neiro_library_default_tile", true)

    /** A horizontal swipe on Neiro's library moves to the next or previous view before the next tab. */
    val librarySwipeViews = preferenceStore.getBoolean("pref_neiro_library_swipe_views", false)

    /** A horizontal swipe on the classic library moves between its category pages, as Mihon's does. */
    val classicSwipeCategories = preferenceStore.getBoolean("pref_neiro_classic_swipe_categories", true)

    /** Browse shows Mihon's Sources, Extensions and Migrate tabs instead of Neiro's one list. */
    val classicBrowse = preferenceStore.getBoolean("pref_neiro_classic_browse", false)

    /** The series page's quick chips, in order and which are on ([neiro.chapters.QuickChipChoice.encode]). */
    val quickChips = preferenceStore.getString("pref_neiro_quick_chips", "")

    /** The feature tour's steps already shown, by name. App state, so a restore into a new install shows them again. */
    val tourSeen = preferenceStore.getStringSet(Preference.appStateKey("neiro_tour_seen"), emptySet())

    companion object {
        /** For code Mihon calls without a context. */
        val instance: HomePreferences by lazy {
            Injekt.get<Application>().metroGraph<HomeGraph>().homePreferences
        }
    }
}

/** The floating tab bar's sizes. */
enum class TabBarSize { DEFAULT, LARGE }

@ContributesTo(AppScope::class)
interface HomeGraph {
    val homePreferences: HomePreferences
}
