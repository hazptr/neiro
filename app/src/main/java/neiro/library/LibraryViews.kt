package neiro.library

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import mihon.core.metro.metroGraph
import neiro.category.CategoryParents
import neiro.home.HomePreferences
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.domain.library.service.LibraryPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.random.Random

/**
 * The library in Neiro's layout shows one view at a time: All (every series once), a top-level category (its own series
 * and its subcategories'), or a subcategory. The views are the library's categories, All first as a category of its
 * own ([ALL_ID]), so everything Mihon does with the current category (select all, random, update) acts on the view.
 * The view shown lasts for the process. The classic library keeps Mihon's categories.
 */
@Inject
@SingleIn(AppScope::class)
class LibraryViews(
    val categoryParents: CategoryParents,
    private val getCategories: GetCategories,
    private val viewLocks: ViewLocks,
    private val libraryPreferences: LibraryPreferences,
    preferenceStore: PreferenceStore,
) {
    /** All's sort while categories sort on their own; unset, All follows the library's default sort. */
    private val allSort = preferenceStore.getObjectFromString(
        "pref_neiro_library_all_sort",
        LibrarySort.default,
        LibrarySort.Serializer::serialize,
        LibrarySort.Serializer::deserialize,
    )

    private val selectedId = MutableStateFlow(ALL_ID)
    private val nestingState = MutableStateFlow(emptyMap<Long, Long>())
    private val viewsState = MutableStateFlow(emptyList<Category>())

    /** The view shown: [ALL_ID] or a category's id. */
    val selected: StateFlow<Long> = selectedId.asStateFlow()

    /** Parent id by child id, as the library's views were last built. */
    val nesting: StateFlow<Map<Long, Long>> = nestingState.asStateFlow()

    /**
     * The library's views in Neiro's layout, All first, as last built: for what shows them outside the library (the
     * tablet rail) without keeping the library's state running.
     */
    val views: StateFlow<List<Category>> = viewsState.asStateFlow()

    /**
     * [views] with the categories' names and order as stored, and the nesting as stored: what shows the views outside
     * the library sees a rename, reorder or nesting at once, without the library's pipeline running.
     */
    val currentViews: Flow<Pair<List<Category>, Map<Long, Long>>> = combine(
        viewsState,
        getCategories.subscribe(),
        categoryParents.observe(),
        viewLocks.state,
    ) { published, categories, parents, locks ->
        current(published, categories.filterNot { locks.isHidden(it.id) }) to parents
    }

    /** Shows the view [id]: [ALL_ID] or a category's id. One the library doesn't have shows All. */
    fun select(id: Long) {
        selectedId.value = id
    }

    /**
     * The library view model's categories: in Neiro's layout All first, and with them the nesting
     * ([ViewCategories]), so the library rebuilds its views when either changes. Hidden views ([ViewLocks]) aren't
     * among them; with Classic library, which has no way to unlock, no locked one is. A locked view shown goes back to
     * All.
     */
    fun of(getCategories: GetCategories): Flow<List<Category>> = combine(
        getCategories.subscribe(),
        HomePreferences.instance.classicLibrary.changes(),
        categoryParents.observe(),
        allSort(),
        viewLocks.state,
    ) { list, classic, parents, sort, locks ->
        if (classic) {
            list.filterNot { locks.isClosed(it.id) }
        } else {
            if (viewLocks.current.isClosed(selectedId.value)) selectedId.value = ALL_ID
            ViewCategories(listOf(all(sort)) + list.filterNot { locks.isHidden(it.id) }, parents)
        }
    }

    /** All's sort: its own with per-category sort on (the default sort until set), else the default sort. */
    private fun allSort(): Flow<LibrarySort> = combine(
        libraryPreferences.categorizedDisplaySettings.changes(),
        libraryPreferences.sortingMode.changes(),
        allSort.changes(),
    ) { perCategory, default, own ->
        if (perCategory && allSort.isSet()) own else default
    }

    /** The library's series ids by category, [grouped] from [categories], as views ([compose]). */
    fun build(
        grouped: Map<Category, List<Long>>,
        categories: List<Category>,
    ): Map<Category, List<Long>> {
        if (categories !is ViewCategories) return grouped
        nestingState.value = categories.parents
        return compose(grouped, categories).also { viewsState.value = it.keys.toList() }
    }

    /** The current category's index in the library's [views]: the view shown in Neiro's layout, else [mihonIndex]. */
    fun index(mihonIndex: Int, views: Collection<Category>?): Int {
        if (views == null || views.firstOrNull()?.id != ALL_ID) return mihonIndex
        val index = indexOf(views, selectedId.value)
        // A deleted category's view (its id may come back with another category) goes back to All
        if (index == 0) selectedId.value = ALL_ID
        return index
    }

    /** [index], also each time the view shown changes. */
    fun watch(index: Flow<Int>): Flow<Int> = combine(index, selectedId) { index, _ -> index }

    companion object {
        /** All's id, a category id no category has. */
        const val ALL_ID = -2L

        val instance: LibraryViews by lazy {
            Injekt.get<Application>().metroGraph<LibraryViewsGraph>().libraryViews
        }

        /** All, sorted with [sort]. */
        fun all(sort: LibrarySort) = Category(id = ALL_ID, name = "", order = -1, flags = sort.flag)

        /**
         * [grouped] (each category's series ids, the default category included when it has any) as views when
         * [categories] are Neiro's ([ViewCategories]): All has every series once, a category with subcategories its own
         * and theirs, each once. Order within a view is left to the library's sort.
         */
        fun compose(grouped: Map<Category, List<Long>>, categories: List<Category>): Map<Category, List<Long>> {
            if (categories !is ViewCategories) return grouped
            val byId = grouped.keys.associateBy { it.id }
            val children = categories.parents.entries
                .filter { (child, parent) -> child in byId && parent in byId }
                .groupBy({ it.value }, { it.key })
            return grouped.mapValues { (category, ids) ->
                when (category.id) {
                    ALL_ID -> grouped.values.flatMapTo(LinkedHashSet()) { it }.toList()
                    in children -> LinkedHashSet(ids).apply {
                        children.getValue(category.id).forEach { addAll(grouped[byId.getValue(it)].orEmpty()) }
                    }.toList()
                    else -> ids
                }
            }
        }

        /**
         * The library's [published] views (All first) with [categories] as stored: their names and order, new ones
         * added, deleted ones gone. The default category stays only where it was (it shows while it has series).
         */
        fun current(published: List<Category>, categories: List<Category>): List<Category> {
            val all = published.firstOrNull()?.takeIf { it.id == ALL_ID } ?: return published
            val hasDefault = published.any { it.id == 0L }
            return listOf(all) + categories.filter { it.id > 0 || (it.id == 0L && hasDefault) }
        }

        /** [id]'s index in [views], or All's (0) when it has none. */
        fun indexOf(views: Iterable<Category>, id: Long): Int = views.indexOfFirst { it.id == id }.coerceAtLeast(0)

        /** [views] as a switcher lists them: each top-level view with its subviews, in order. */
        fun tree(views: List<Category>, parents: Map<Long, Long>): List<ViewNode> {
            val ids = views.mapTo(HashSet()) { it.id }
            val children = views.filter { parents[it.id] in ids }.groupBy { parents.getValue(it.id) }
            return views.filter { parents[it.id] !in ids }.map { ViewNode(it, children[it.id].orEmpty()) }
        }

        /** The category an update of [view] covers: none, the whole library under Mihon's rules, for All. */
        fun updateCategory(view: Category?): Category? = view?.takeUnless { it.id == ALL_ID }

        /**
         * Sets All's sort while categories sort on their own, in its own preference: the library's default sort, which
         * new categories start with, stays. Returns false for any other case, for Mihon to set (with one sort for all,
         * All's is everyone's).
         */
        fun setSort(
            category: Category?,
            type: LibrarySort.Type,
            direction: LibrarySort.Direction,
            preferences: LibraryPreferences,
        ): Boolean {
            if (category?.id != ALL_ID || !preferences.categorizedDisplaySettings.get()) return false
            if (type == LibrarySort.Type.Random) preferences.randomSortSeed.set(Random.nextInt())
            instance.allSort.set(LibrarySort(type, direction))
            return true
        }
    }
}

/** A top-level view and its subviews. */
data class ViewNode(val view: Category, val children: List<Category>)

/** The library's categories in Neiro's layout, All first, with [parents] (parent id by child id). */
class ViewCategories(
    private val categories: List<Category>,
    val parents: Map<Long, Long>,
) : List<Category> by categories {

    override fun equals(other: Any?): Boolean =
        other is ViewCategories && categories == other.categories && parents == other.parents

    override fun hashCode(): Int = 31 * categories.hashCode() + parents.hashCode()

    override fun toString(): String = "ViewCategories($categories, $parents)"
}

@ContributesTo(AppScope::class)
interface LibraryViewsGraph {
    val libraryViews: LibraryViews
}
