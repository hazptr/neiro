package neiro.home

import android.app.Application
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import mihon.core.metro.metroGraph
import neiro.place.PlaceReader
import neiro.story.SeriesModels
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** How the home screen, the library, Browse and the series page are laid out. */
@Inject
@SingleIn(AppScope::class)
class HomePreferences(private val preferenceStore: PreferenceStore) {

    /** In a wide window: the tabs stand at its side, not at the foot. */
    val tabsAtSide = preferenceStore.getBoolean("pref_neiro_tabs_at_side", false)

    /** Where the library's views are while [tabsAtSide]. */
    val sideCategories = preferenceStore.getEnum("pref_neiro_side_categories", SideCategories.UNDER_LIBRARY)

    /** In a window with the room: a series opens beside the app's places, not over them. */
    val seriesBeside = preferenceStore.getBoolean("pref_neiro_series_beside", false)

    /** Where a series' chapters stand beside it: they come first. */
    val seriesAtEnd = preferenceStore.getBoolean("pref_neiro_series_at_end", false)

    /** How big the tab bar's tabs and icons are. */
    val tabBarSize = preferenceStore.getEnum("pref_neiro_tab_bar_size", TabBarSize.DEFAULT)

    /** The tab bar shows the selected tab's name next to its icon, when it fits. */
    val tabBarLabels = preferenceStore.getBoolean("pref_neiro_tab_bar_labels", true)

    /** The tabs in the bar ([HomeTabs.save]). */
    val tabs = preferenceStore.getString("pref_neiro_tabs", "")

    val opensOn = preferenceStore.getEnum("pref_neiro_opens_on", OpensOn.READING)

    /** A horizontal swipe moves to the next or previous tab, and through Home's words. */
    val swipeTabs = preferenceStore.getBoolean("pref_neiro_swipe_tabs", true)

    /** The search, the words and the tabs go as a list scrolls down, and come back as it scrolls up. */
    val hideBars = preferenceStore.getBoolean("pref_neiro_hide_bars", true)

    /** The library was seen with series in it. App state, so a new install opens one again. */
    val libraryOpened = preferenceStore.getBoolean(Preference.appStateKey("neiro_library_opened"), false)

    /** The library's views have an All tile; without it All still shows when opened from a search. */
    val libraryAllTile = preferenceStore.getBoolean("pref_neiro_library_all_tile", true)

    /** The library's views have a tile for the default category, while it has series. */
    val libraryDefaultTile = preferenceStore.getBoolean("pref_neiro_library_default_tile", true)

    /** A horizontal swipe on the library moves to the next or previous view before the next tab. */
    val librarySwipeViews = preferenceStore.getBoolean("pref_neiro_library_swipe_views", false)

    /** A tap on a cover in the library or in Home's Try next goes to the series page, instead of opening the series in place. */
    val libraryCoverToPage = preferenceStore.getBoolean("pref_neiro_library_cover_to_page", false)

    /** Home also shows series for adults ([HomeChoice.isAdult]). */
    val homeAdult = preferenceStore.getBoolean("pref_neiro_home_adult", false)

    /** Home loads the first pages of the chapter Continue opens ([LoadAhead]). */
    val loadAhead = preferenceStore.getBoolean("pref_neiro_home_load_ahead", false)

    /** The bar of a Neiro that had six tabs, for [HomeLayout.LIBRARY_FIRST]. */
    private val oldTabs = preferenceStore.getString(Preference.appStateKey("neiro_old_tabs"), HomeTabs.MIHONS)

    var layout: HomeLayout
        get() = if (HomeRoute in HomeTabs.parse(tabs.get())) HomeLayout.HOME_FIRST else HomeLayout.LIBRARY_FIRST
        set(layout) {
            val isOld = layout == HomeLayout.LIBRARY_FIRST
            val bar = tabsOf(layout)
            tabs.set(HomeTabs.save(bar))
            opensOn.set(OpensOn.first(bar))
            libraryCoverToPage.set(isOld)
            tabsAtSide.set(isOld)
        }

    fun tabsOf(layout: HomeLayout): List<TopLevelRoute> =
        if (layout == HomeLayout.LIBRARY_FIRST) HomeTabs.parse(oldTabs.get()) else HomeTabs.places

    /**
     * Moves the tabs of a Neiro that had six to [tabs] and [opensOn], also from an older backup restored since: as they
     * were where the app is laid out as before.
     */
    fun carryOldTabs() {
        val order = preferenceStore.getString("pref_neiro_tab_order", "")
        val hidden = preferenceStore.getStringSet("pref_neiro_hidden_tabs", emptySet())
        RETIRED.forEach { preferenceStore.getString(it).delete() }
        if (!order.isSet() && !hidden.isSet()) return
        oldTabs.set(HomeTabs.save(HomeTabs.oldBar(order.get(), hidden.get())))
        if (layout == HomeLayout.LIBRARY_FIRST) {
            layout = HomeLayout.LIBRARY_FIRST
        } else {
            val (bar, start) = HomeTabs.carryOver(order.get(), hidden.get())
            tabs.set(HomeTabs.save(bar))
            opensOn.set(start)
        }
        order.delete()
        hidden.delete()
    }

    companion object {
        /** Settings that are gone, also from an older backup. */
        private val RETIRED = listOf(
            "pref_neiro_floating_nav_bar",
            "pref_neiro_library_all_image",
            "pref_neiro_library_default_image",
            "pref_neiro_library_continue",
            "pref_neiro_classic_library",
            "pref_neiro_classic_swipe_categories",
            "pref_neiro_classic_browse",
            "pref_neiro_quick_chips",
        )

        /** For what nothing is injected into: composables and code Mihon calls. */
        val instance: HomePreferences by lazy {
            Injekt.get<Application>().metroGraph<HomeGraph>().homePreferences
        }
    }
}

/** Where the library's views are while the tabs are at the side. */
enum class SideCategories(val title: StringResource) {
    /** Between the places, on every tab. */
    UNDER_LIBRARY(MR.strings.neiro_side_categories_under),

    /** At the top, while the library shows: the places never move. */
    TOP(MR.strings.neiro_side_categories_top),

    /** In the library's header, as with the tabs at the foot. */
    HEADER(MR.strings.neiro_side_categories_header),
}

/** The tab bar's sizes. */
enum class TabBarSize { DEFAULT, LARGE }

@ContributesTo(AppScope::class)
interface HomeGraph {
    val homePreferences: HomePreferences
    val homeData: HomeData
    val savedPages: SavedPages
    val getManga: GetManga
    val placeReader: PlaceReader
    val seriesModels: SeriesModels
}
