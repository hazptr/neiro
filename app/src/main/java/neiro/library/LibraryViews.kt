package neiro.library

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import mihon.core.metro.metroGraph
import neiro.category.CategoryParents
import neiro.data.db.NeiroDb
import neiro.home.HomePreferences
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.domain.library.service.LibraryPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.random.Random

/**
 * The library shows one view at a time: All (every series once), a top-level category (its own series
 * and its subcategories'), or a subcategory. The views are the library's categories, All first as a category of its
 * own ([ALL_ID]), so everything Mihon does with the current category (select all, random, update) acts on the view.
 * The view shown is kept for the next start.
 */
@Inject
@SingleIn(AppScope::class)
class LibraryViews(
    val categoryParents: CategoryParents,
    private val getCategories: GetCategories,
    private val db: NeiroDb,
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

    private val selectedId = MutableStateFlow(HOME_ID)

    /** [selectedId] as it was last, taken up again once the locks are known ([of]). */
    private val lastShown = preferenceStore.getLong(Preference.appStateKey("neiro_library_view"), HOME_ID)

    private val nestingState = MutableStateFlow(emptyMap<Long, Long>())
    private val viewsState = MutableStateFlow(emptyList<Category>())

    /** The view shown: [ALL_ID] or a category's id; [HOME_ID] until the library has built its views. */
    val selected: StateFlow<Long> = selectedId.asStateFlow()

    /** Parent id by child id, as the library's views were last built. */
    val nesting: StateFlow<Map<Long, Long>> = nestingState.asStateFlow()

    /**
     * The library's views, All first, as last built: for what shows them outside the library (the
     * bar at the side) without keeping the library's state running.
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
        current(published.ifEmpty { unbuilt() }, categories.filterNot { locks.isHidden(it.id) }) to parents
    }

    /** What [current] needs of the views before the library has been opened: All, and the default category if it's used. */
    private suspend fun unbuilt(): List<Category> {
        val isUsed = isDefaultUsed(db, HiddenSeries.hidden.first())
        return listOfNotNull(all(LibrarySort.default), Category(0, "", 0, 0).takeIf { isUsed })
    }

    /** How many views the library lists now ([listed]). */
    suspend fun listedNow(): Int {
        val (views, parents) = currentViews.first()
        return listed(tiles(tree(views, parents), withoutTileNow, selectedId.value)).size
    }

    /** Shows the view [id]: [ALL_ID] or a category's id. One the library doesn't have shows the first ([home]). */
    fun select(id: Long) {
        selectedId.value = id
        if (lastShown.get() != id) lastShown.set(id)
    }

    /** The views without a tile, now and after each change. */
    val withoutTile: Flow<Set<Long>> = combine(
        HomePreferences.instance.libraryAllTile.changes(),
        HomePreferences.instance.libraryDefaultTile.changes(),
        ::withoutTile,
    )

    /** The views without a tile now. */
    val withoutTileNow: Set<Long>
        get() = withoutTile(
            HomePreferences.instance.libraryAllTile.get(),
            HomePreferences.instance.libraryDefaultTile.get(),
        )

    /** Gives All ([ALL_ID]) or the default category (0) its tile or takes it; the view shown goes with its tile. */
    fun setTile(id: Long, shown: Boolean) {
        val preferences = HomePreferences.instance
        (if (id == ALL_ID) preferences.libraryAllTile else preferences.libraryDefaultTile).set(shown)
        if (!shown && selectedId.value == id) select(HOME_ID)
    }

    /**
     * The library view model's categories: All first, and with them the nesting
     * ([ViewCategories]), so the library rebuilds its views when either changes. Hidden views ([ViewLocks]) aren't
     * among them; a locked or deleted view shown goes back to the first ([home]).
     */
    fun of(getCategories: GetCategories): Flow<List<Category>> {
        var last: List<Category>? = null
        return combine(
            getCategories.subscribe(),
            categoryParents.observe(),
            allSort(),
            viewLocks.state,
        ) { list, parents, sort, locks ->
            val isClosed = viewLocks.current::isClosed
            // Only a start has none while one was kept
            if (selectedId.value == HOME_ID) selectedId.value = restored(lastShown.get(), withoutTileNow, isClosed)
            // Only a list just read tells of a deleted category (its id may come back with another one): while the
            // library is away the last one stands still, and doesn't have a category made since
            val isDeleted = list !== last && selectedId.value > 0 && list.none { it.id == selectedId.value }
            last = list
            if (isDeleted || isClosed(selectedId.value)) select(HOME_ID)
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
        val parents = (categories as? ViewCategories)?.parents.orEmpty()
        nestingState.value = parents
        return compose(grouped, parents).also { viewsState.value = it.keys.toList() }
    }

    /** The current category's index in the library's [views]: the view shown, [mihonIndex] until there are any. */
    fun index(mihonIndex: Int, views: Collection<Category>?): Int {
        if (views.isNullOrEmpty()) return mihonIndex
        val selected = selectedId.value
        if (views.any { it.id == selected }) return indexOf(views, selected)
        // One missing may only be too new for these views: the first shows until they have it
        val first = home(views.toList(), nestingState.value, withoutTileNow, viewLocks.current::isClosed)
        if (selected == HOME_ID) select(first)
        return indexOf(views, first)
    }

    /** [index], also each time the view shown changes. */
    fun watch(index: Flow<Int>): Flow<Int> = combine(index, selectedId) { index, _ -> index }

    companion object {
        /** All's id, a category id no category has. */
        const val ALL_ID = -2L

        /** Stands for the first view ([home]) until the library's views are known. */
        const val HOME_ID = -3L

        /** The view to start on, [kept] from the last time: the first one for a view that is locked or lost its tile. */
        fun restored(kept: Long, withoutTile: Set<Long>, isClosed: (Long) -> Boolean): Long =
            if (kept in withoutTile || isClosed(kept)) HOME_ID else kept

        /** Whether a series of the library, not one of [hidden], is in the default category: in no other, or in it too. */
        internal suspend fun isDefaultUsed(db: NeiroDb, hidden: Set<Long>): Boolean = withContext(Dispatchers.IO) {
            db.queryOne(
                """
                SELECT 1 FROM manga WHERE user_favorite_at IS NOT NULL
                AND id NOT IN (SELECT value FROM json_each(?))
                AND (
                    NOT EXISTS (SELECT 1 FROM manga_category WHERE manga_id = manga.id)
                    OR EXISTS (SELECT 1 FROM manga_category WHERE manga_id = manga.id AND category_id = 0)
                )
                LIMIT 1
                """,
                Json.encodeToString(hidden),
            ) { } != null
        }

        private fun withoutTile(all: Boolean, default: Boolean): Set<Long> =
            setOfNotNull(ALL_ID.takeUnless { all }, 0L.takeUnless { default })

        /**
         * The view the library starts on and goes back to: the first of [views] with a tile (not in [withoutTile])
         * that isn't locked ([isClosed]), All when there is none.
         */
        fun home(
            views: List<Category>,
            parents: Map<Long, Long>,
            withoutTile: Set<Long>,
            isClosed: (Long) -> Boolean,
        ): Long = tree(views, parents).firstOrNull { it.view.id !in withoutTile && !isClosed(it.view.id) }?.view?.id
            ?: ALL_ID

        /**
         * [tree] as tiles: without the views in [withoutTile], but with the one [shown]; all of them if none is left.
         * None without a category of the user's own: All and the default category list the same then.
         */
        fun tiles(tree: List<ViewNode>, withoutTile: Set<Long>, shown: Long): List<ViewNode> =
            if (tree.none { it.view.id > 0 }) {
                emptyList()
            } else {
                tree.filter { it.view.id !in withoutTile || it.view.id == shown }.ifEmpty { tree }
            }

        /** The views of [tiles] one after the other, subviews under their own; All while there is nothing else. */
        fun listed(tiles: List<ViewNode>): List<Category> =
            tiles.flatMap { node -> listOf(node.view) + node.children }.ifEmpty { listOf(all(LibrarySort.default)) }

        /**
         * The view a swipe from [shown] goes to in [tiles], [step] 1 for the next and -1 for the previous, a view's
         * subviews after it; past the locked ones ([isClosed]), null at the end.
         */
        fun neighbour(tiles: List<ViewNode>, shown: Long, step: Int, isClosed: (Long) -> Boolean): Long? {
            val ids = tiles.flatMap { node -> listOf(node.view.id) + node.children.map { it.id } }
            val index = ids.indexOf(shown)
            if (index < 0) return null
            return generateSequence(index + step) { it + step }
                .map { ids.getOrNull(it) }
                .takeWhile { it != null }
                .firstOrNull { !isClosed(it!!) }
        }

        val instance: LibraryViews by lazy {
            Injekt.get<Application>().metroGraph<LibraryViewsGraph>().libraryViews
        }

        /** All, sorted with [sort]. */
        fun all(sort: LibrarySort) = Category(id = ALL_ID, name = "", order = -1, flags = sort.flag)

        /**
         * [grouped] (each category's series ids, the default category included when it has any) as views: All has
         * every series once, a category with subcategories its own and theirs ([parents]: parent id by child id), each
         * once. Order within a view is left to the library's sort.
         */
        fun compose(grouped: Map<Category, List<Long>>, parents: Map<Long, Long>): Map<Category, List<Long>> {
            val byId = grouped.keys.associateBy { it.id }
            val children = parents.entries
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

/** The library's categories, All first, with [parents] (parent id by child id). */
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
