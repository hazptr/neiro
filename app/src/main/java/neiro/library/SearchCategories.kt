package neiro.library

import tachiyomi.domain.category.model.Category

/** While the library is searched, only the categories with results show. */
object SearchCategories {

    /**
     * [categories] without the ones [grouped] has no titles for, while [query] is set. All of them when none has a
     * result, so the library still offers its global search.
     */
    fun shown(categories: List<Category>, grouped: Map<Category, List<Long>>, query: String?): List<Category> {
        if (query.isNullOrEmpty()) return categories
        return categories.filter { !grouped[it].isNullOrEmpty() }.ifEmpty { categories }
    }
}
