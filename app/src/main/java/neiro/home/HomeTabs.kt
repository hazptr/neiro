package neiro.home

import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.ui.browse.BrowseTab
import eu.kanade.tachiyomi.ui.history.HistoryTab
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.more.MoreTab
import eu.kanade.tachiyomi.ui.updates.UpdatesTab
import tachiyomi.i18n.MR

/** The home screen's tabs in the user's order, without the ones they hid. */
object HomeTabs {

    /** The tabs the settings list, in Mihon's order. */
    val all: List<Tab> = listOf(LibraryTab, UpdatesTab, HistoryTab, BrowseTab, MoreTab)

    /** The tab that holds Settings, which can't be hidden. */
    const val MORE = "more"

    /** [tab]'s id in the saved order and hidden set, or null for a tab Neiro doesn't know. */
    fun id(tab: cafe.adriel.voyager.navigator.tab.Tab): String? = when (tab) {
        LibraryTab -> "library"
        UpdatesTab -> "updates"
        HistoryTab -> "history"
        BrowseTab -> "browse"
        MoreTab -> MORE
        else -> null
    }

    /** [tabs] as the user arranged them; [current] stays listed while it's open even when hidden. */
    fun arrange(
        tabs: List<Tab>,
        order: List<String>,
        hidden: Set<String>,
        current: cafe.adriel.voyager.navigator.tab.Tab?,
    ): List<Tab> = arrange(tabs, ::id, order, hidden, tabs.firstOrNull { it == current })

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

    /** [tab]'s name, the one its own options give; those can only be read inside the home screen's navigator. */
    fun title(tab: Tab): StringResource = when (tab) {
        LibraryTab -> MR.strings.label_library
        UpdatesTab -> MR.strings.label_recent_updates
        HistoryTab -> MR.strings.label_recent_manga
        BrowseTab -> MR.strings.browse
        else -> MR.strings.label_more
    }

    /** [order] parsed from its saved form. */
    fun parseOrder(saved: String): List<String> = saved.split(',').map(String::trim).filter(String::isNotEmpty)
}
