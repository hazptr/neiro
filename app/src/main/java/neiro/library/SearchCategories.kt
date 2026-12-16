package neiro.library

import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import neiro.home.HomePreferences
import tachiyomi.domain.category.model.Category

/**
 * The categories the library's pager shows: while it is searched, only those with results (all of them when none has
 * one, so the library still offers its global search). The view model keeps every category and its index into them,
 * so [View.page] and [onPage] translate between the two. The classic library shows them all.
 */
object SearchCategories {

    class View(val categories: List<Category>, val page: Int, val onChangePage: (Int) -> Unit)

    // The library's latest lists, read by [onPage]: the pager reports pages from an effect that keeps the callback it
    // started with
    private var all = emptyList<Category>()
    private var shown = emptyList<Category>()
    private var update: (Int) -> Unit = {}

    fun view(state: LibraryViewModel.State, updateActiveCategoryIndex: (Int) -> Unit): View {
        all = state.displayedCategories
        val filter = !state.searchQuery.isNullOrEmpty() && !HomePreferences.instance.classicLibrary.get()
        shown = if (filter) all.filter { state.getItemsForCategory(it).isNotEmpty() }.ifEmpty { all } else all
        update = updateActiveCategoryIndex
        val page = if (filter) {
            shown.indexOf(
                state.activeCategory,
            ).coerceAtLeast(0)
        } else {
            state.coercedActiveCategoryIndex
        }
        return View(shown, page, ::onPage)
    }

    /** Makes the category on the pager's [page] the library's active one. */
    fun onPage(page: Int) {
        shown.getOrNull(page)?.let { update(all.indexOf(it)) }
    }
}
