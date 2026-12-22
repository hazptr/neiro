package neiro.library

import androidx.work.Data
import neiro.home.HomePreferences
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.service.LibraryPreferences

/**
 * A library update of one view in Neiro's layout: a category with subcategories updates their series too. The
 * library update job gets the ids under [KEY]; without them it updates Mihon's one category. A view's part in the
 * global update is Mihon's own include and exclude sets ([setting], [set]), the same as its Global update categories
 * screen; a subcategory has its own like any category.
 */
object LibraryViewUpdate {

    /** A view's own setting for the global update: in neither of Mihon's sets, in its include set, in its exclude set. */
    enum class Setting { Default, Include, Exclude }

    const val KEY = "neiro_categories"

    /** The categories an update of [category] covers, when it is more than [category] alone; else null. */
    suspend fun ids(category: Category?): LongArray? {
        if (category == null || HomePreferences.instance.classicLibrary.get()) return null
        return updateIds(category.id, LibraryViews.instance.categoryParents.get())?.toLongArray()
    }

    /** [categoryId] and its subcategories ([parents]: parent id by child id), or null when it has none. */
    fun updateIds(categoryId: Long, parents: Map<Long, Long>): Set<Long>? {
        val children = parents.filterValues { it == categoryId }.keys
        if (children.isEmpty()) return null
        return linkedSetOf(categoryId) + children
    }

    /** Whether a series is in the update of [categoryId], with the categories in [inputData] when it has them. */
    fun inCategories(inputData: Data, categoryId: Long): (LibraryManga) -> Boolean {
        val ids = inputData.getLongArray(KEY)?.toSet() ?: setOf(categoryId)
        return { manga -> manga.categories.any(ids::contains) }
    }

    /** [categoryId]'s setting, as Mihon's Global update categories hold it. */
    fun setting(categoryId: Long, preferences: LibraryPreferences): Setting {
        val id = categoryId.toString()
        return when {
            id in preferences.updateCategoriesExclude.get() -> Setting.Exclude
            id in preferences.updateCategories.get() -> Setting.Include
            else -> Setting.Default
        }
    }

    /** Sets [categoryId]'s setting in Mihon's Global update categories: one of its sets, or neither for Default. */
    fun set(categoryId: Long, setting: Setting, preferences: LibraryPreferences) {
        val id = categoryId.toString()
        preferences.updateCategories.getAndSet { if (setting == Setting.Include) it + id else it - id }
        preferences.updateCategoriesExclude.getAndSet { if (setting == Setting.Exclude) it + id else it - id }
    }

    /**
     * Whether the global update leaves out the series of [categoryId] with Mihon's [included] and [excluded] sets:
     * excluded, or not included while some categories are.
     */
    fun paused(categoryId: Long, included: Set<Long>, excluded: Set<Long>): Boolean =
        categoryId in excluded || (included.isNotEmpty() && categoryId !in included)
}
