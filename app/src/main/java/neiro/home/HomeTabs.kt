package neiro.home

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import tachiyomi.i18n.MR

/**
 * What stands in the bar, in the user's order. Updates and History are words on Home, or tabs when the user puts them
 * in the bar: never both.
 */
object HomeTabs {

    /** The bar as it comes. */
    val places: List<TopLevelRoute> =
        listOf(HomeRoute, TopLevelRoute.Library, TopLevelRoute.Browse, TopLevelRoute.More)

    /** Home's own when they aren't tabs. */
    val lists: Set<TopLevelRoute> = linkedSetOf(TopLevelRoute.Updates, TopLevelRoute.History)

    /** All that can stand in it. */
    val all: List<TopLevelRoute> = places + lists + DownloadsRoute

    /** [tab]'s id in the saved bar, or null for a tab Neiro doesn't know. */
    fun id(tab: TopLevelRoute): String? = when (tab) {
        HomeRoute -> "home"
        TopLevelRoute.Library -> "library"
        TopLevelRoute.Updates -> "updates"
        TopLevelRoute.History -> "history"
        TopLevelRoute.Browse -> "browse"
        TopLevelRoute.More -> "more"
        DownloadsRoute -> "downloads"
        else -> null
    }

    /** The name of [tab], one of [all], as its own options give it; those only resolve inside the home screen. */
    fun title(tab: TopLevelRoute): StringResource = when (tab) {
        HomeRoute -> MR.strings.neiro_home
        TopLevelRoute.Library -> MR.strings.label_library
        TopLevelRoute.Updates -> MR.strings.label_recent_updates
        TopLevelRoute.History -> MR.strings.label_recent_manga
        TopLevelRoute.Browse -> MR.strings.browse
        TopLevelRoute.More -> MR.strings.label_more
        DownloadsRoute -> MR.strings.pref_category_downloads
        else -> error("Not a home tab: $tab")
    }

    /** The bar from its saved form, with More, which holds Settings, whatever else is left out. */
    fun parse(saved: String): List<TopLevelRoute> {
        val tabs = split(saved).mapNotNull { id -> all.firstOrNull { id(it) == id } }.distinct()
        return when {
            tabs.isEmpty() -> places
            TopLevelRoute.More !in tabs -> tabs + TopLevelRoute.More
            else -> tabs
        }
    }

    /** [bar] with Updates and History as tabs, after the library, or without either. */
    fun withLists(bar: List<TopLevelRoute>, inBar: Boolean): List<TopLevelRoute> {
        if (!inBar) return bar - lists
        val at = bar.indexOf(TopLevelRoute.Library).takeIf { it >= 0 } ?: bar.indexOf(HomeRoute)
        return bar.take(at + 1) + (lists - bar.toSet()) + bar.drop(at + 1)
    }

    /** [bar] in its saved form, empty for the one it comes with. */
    fun save(bar: List<TopLevelRoute>): String =
        if (bar == places) "" else bar.mapNotNull(::id).joinToString(",")

    /** What Home shows with this [bar], one at a time: what is being read, and the lists that aren't tabs. */
    fun words(bar: List<TopLevelRoute>): List<TopLevelRoute> =
        listOf(HomeRoute) + lists.filter { it !in bar }

    /** The tab [route] is under. */
    fun placeOf(route: TopLevelRoute, bar: List<TopLevelRoute>): TopLevelRoute =
        if (route in words(bar)) HomeRoute else route

    /** Where the app opens and Back ends: [opensOn], or the first tab when that isn't in the [bar]. */
    fun start(opensOn: OpensOn, bar: List<TopLevelRoute>): TopLevelRoute =
        opensOn.route.takeIf { placeOf(it, bar) in bar } ?: bar.first()

    /**
     * What the tabs of a Neiro that had six come to. Its [order] and [hidden] tabs are kept among the four places;
     * Updates and History, which nobody had to add there, are Home's words. A bar that started with a tab the user
     * put there still opens on that one.
     */
    fun carryOver(order: String, hidden: Set<String>): Pair<List<TopLevelRoute>, OpensOn> {
        val known = split(order)
        val old = oldOrder(order)
        val first = old.first { it !in hidden || it == "more" }
        val opensOn = when (first) {
            "updates" -> OpensOn.NEW
            "browse" -> OpensOn.BROWSE
            // The first of those releases' own order
            "library" -> if ("home" in known) OpensOn.LIBRARY else OpensOn.READING
            else -> OpensOn.READING
        }
        val bar = old.filter { it !in hidden }.mapNotNull { id -> places.firstOrNull { id(it) == id } }
        val withHome = if (HomeRoute in bar) bar else listOf(HomeRoute) + bar
        return parse(save(withHome)) to opensOn
    }

    /** The bar of a Neiro that had six tabs as it was, without Home. */
    fun oldBar(order: String, hidden: Set<String>): List<TopLevelRoute> = oldOrder(order)
        .filter { it !in hidden || it == "more" }
        .mapNotNull { id -> (all - HomeRoute).firstOrNull { id(it) == id } }
        .distinct()

    private fun oldOrder(order: String): List<String> =
        split(order).let { known -> known + split(MIHONS).filter { it !in known } }

    /** Mihon's tabs, saved. */
    const val MIHONS = "library,updates,history,browse,more"

    private fun split(saved: String): List<String> = saved.split(',').map(String::trim).filter(String::isNotEmpty)
}

/** What setup asks of the tabs as one; each part of it can be changed alone in the settings. */
enum class HomeLayout(val title: StringResource) {
    /** The app as it was before Home: the old tabs, and a cover opens the series page. */
    LIBRARY_FIRST(MR.strings.neiro_setup_library_first),

    HOME_FIRST(MR.strings.neiro_setup_home_first),
}

/** What the app opens on. */
enum class OpensOn(val route: TopLevelRoute, val title: StringResource) {
    READING(HomeRoute, MR.strings.neiro_home_reading),
    NEW(TopLevelRoute.Updates, MR.strings.neiro_home_word_new),
    LIBRARY(TopLevelRoute.Library, MR.strings.label_library),
    BROWSE(TopLevelRoute.Browse, MR.strings.browse),
    ;

    companion object {
        /** The first of [bar]; [READING] comes to that too where it has no word of its own. */
        fun first(bar: List<TopLevelRoute>): OpensOn = entries.firstOrNull { it.route == bar.first() } ?: READING
    }
}
