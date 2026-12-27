package neiro.library

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import neiro.category.CategoryParents
import neiro.uploads.ChapterListCounts
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetLibraryManga

/** What stands by a view's name. */
@Immutable
data class ViewLook(
    /** The running library update's progress over the view's series, while some are still to update. */
    val progress: Float? = null,
    /** Whether the global update leaves the view's own series out. */
    val paused: Boolean = false,
    /** Locked now ([ViewLocks]): a padlock instead of its marks. */
    val locked: Boolean = false,
    /**
     * Its lock, open for this session: an open padlock, or an eye for a hidden view shown. All has the padlock while any
     * is open.
     */
    val opened: ViewLock? = null,
)

/** Mihon's include and exclude sets for the global update, as Mihon's settings keep them. */
@Immutable
data class ViewLooks(
    val included: Set<Long> = emptySet(),
    val excluded: Set<Long> = emptySet(),
) {
    /** [viewId]'s look, with the running update's [progress] (by view id). */
    fun of(viewId: Long, progress: Map<Long, Float>): ViewLook {
        return ViewLook(
            progress = progress[viewId],
            paused = viewId != LibraryViews.ALL_ID && LibraryViewUpdate.paused(viewId, included, excluded),
        )
    }
}

/** The views a series in [categories] is in: All, each of them (the default one without any) and their parents. */
internal fun viewsOf(categories: List<Long>, parents: Map<Long, Long>): Set<Long> = buildSet {
    add(LibraryViews.ALL_ID)
    categories.ifEmpty { listOf(0L) }.forEach { category ->
        add(category)
        parents[category]?.let(::add)
    }
}

/** Whether the global update skips a view, and each view's unread chapters. Each kept while shown. */
@Inject
@SingleIn(AppScope::class)
class LibraryLooks(
    getLibraryManga: GetLibraryManga,
    categoryParents: CategoryParents,
    preferences: LibraryPreferences,
) {
    private val scope = CoroutineScope(SupervisorJob())

    val looks: StateFlow<ViewLooks> = combine(
        preferences.updateCategories.changes(),
        preferences.updateCategoriesExclude.changes(),
    ) { include, exclude ->
        ViewLooks(
            included = include.mapNotNullTo(HashSet()) { it.toLongOrNull() },
            excluded = exclude.mapNotNullTo(HashSet()) { it.toLongOrNull() },
        )
    }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), ViewLooks())

    /**
     * Unread chapters by view id, of the whole library (a search or filter leaves them alone); none with Mihon's
     * unread badges off. It reads and counts the library after each change: collect it only where they show.
     */
    val unread: StateFlow<Map<Long, Long>> = preferences.unreadBadge.changes()
        .flatMapLatest { isShown ->
            if (!isShown) return@flatMapLatest flowOf(emptyMap<Long, Long>())
            combine(
                ChapterListCounts.library(HiddenSeries.library(getLibraryManga.subscribe())),
                categoryParents.observe(),
            ) { library, parents -> unread(library, parents) }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    companion object {
        /** Each view's unread chapters, as the library's covers count them, each series once. */
        fun unread(library: List<LibraryManga>, parents: Map<Long, Long>): Map<Long, Long> {
            val sums = HashMap<Long, Long>()
            library.forEach { item ->
                if (item.unreadCount <= 0) return@forEach
                viewsOf(item.categories, parents).forEach { sums.merge(it, item.unreadCount, Long::plus) }
            }
            return sums
        }
    }
}

@ContributesTo(AppScope::class)
interface LibraryLooksGraph {
    val libraryLooks: LibraryLooks
}
