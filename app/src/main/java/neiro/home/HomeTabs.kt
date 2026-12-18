package neiro.home

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import tachiyomi.i18n.MR

/** The home screen's tabs in the user's order, without the ones they hid. */
object HomeTabs {

    /** The tabs the settings list, in Mihon's order. */
    val all: List<TopLevelRoute> = listOf(
        TopLevelRoute.Library,
        TopLevelRoute.Updates,
        TopLevelRoute.History,
        TopLevelRoute.Browse,
        TopLevelRoute.More,
    )

    /** The tab that holds Settings, which can't be hidden. */
    const val MORE = "more"

    /** [tab]'s id in the saved order and hidden set, or null for a tab Neiro doesn't know. */
    fun id(tab: TopLevelRoute): String? = when (tab) {
        TopLevelRoute.Library -> "library"
        TopLevelRoute.Updates -> "updates"
        TopLevelRoute.History -> "history"
        TopLevelRoute.Browse -> "browse"
        TopLevelRoute.More -> MORE
        else -> null
    }

    /** [tabs] as the user arranged them; [current] stays listed while it's open even when hidden. */
    fun arrange(
        tabs: List<TopLevelRoute>,
        order: List<String>,
        hidden: Set<String>,
        current: TopLevelRoute?,
    ): List<TopLevelRoute> = arrange(tabs, ::id, order, hidden, tabs.firstOrNull { it == current })

    /**
     * [items] sorted by [order], minus [hidden] ones. An item missing from [order] goes right after the item
     * before it in [items], so a tab Mihon adds shows next to its neighbour. [MORE] is never hidden, and [current] shows even when hidden.
     */
    fun <T : Any> arrange(
        items: List<T>,
        id: (T) -> String?,
        order: List<String>,
        hidden: Set<String>,
        current: T?,
    ): List<T> {
        val listed = order.mapNotNull { key -> items.firstOrNull { id(it) == key } }.distinct()
        val sorted = listed.toMutableList()
        items.forEachIndexed { index, item ->
            if (item !in listed) sorted.add(if (index == 0) 0 else sorted.indexOf(items[index - 1]) + 1, item)
        }
        return sorted.filter { item ->
            val key = id(item)
            key == null || key == MORE || key !in hidden || item == current
        }
    }

    /** The name of [tab], one of [all], as its own options give it; those only resolve inside the home screen. */
    fun title(tab: TopLevelRoute): StringResource = when (tab) {
        TopLevelRoute.Library -> MR.strings.label_library
        TopLevelRoute.Updates -> MR.strings.label_recent_updates
        TopLevelRoute.History -> MR.strings.label_recent_manga
        TopLevelRoute.Browse -> MR.strings.browse
        TopLevelRoute.More -> MR.strings.label_more
        else -> error("Not a home tab: $tab")
    }

    /** [order] parsed from its saved form. */
    fun parseOrder(saved: String): List<String> = saved.split(',').map(String::trim).filter(String::isNotEmpty)
}
