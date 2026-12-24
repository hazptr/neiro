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
    /** Unread chapters of the view's series, each series once; 0 with Mihon's unread badges off. */
    val unread: Long = 0,
    /** The running library update's progress over the view's series, while some are still to update. */
    val progress: Float? = null,
    /** Whether the global update leaves the view's own series out. */
    val paused: Boolean = false,
    /** Locked now ([ViewLocks]): a padlock instead of its marks. */
    val locked: Boolean = false,
    /** Its lock, open for this session: a small open padlock, or an eye for a hidden view shown. */
    val opened: ViewLock? = null,
)

/** Every view's marks, from the whole library (a search or filter leaves them alone). */
@Immutable
data class ViewLooks(
    /** Unread chapters by view id. */
    val unread: Map<Long, Long> = emptyMap(),
    /** Mihon's include and exclude sets for the global update, as Mihon's settings keep them. */
    val included: Set<Long> = emptySet(),
    val excluded: Set<Long> = emptySet(),
) {
    /** [viewId]'s look, with the running update's [progress] (by view id). */
    fun of(viewId: Long, progress: Map<Long, Float>): ViewLook {
        return ViewLook(
            unread = unread[viewId] ?: 0,
            progress = progress[viewId],
            paused = viewId != LibraryViews.ALL_ID && LibraryViewUpdate.paused(viewId, included, excluded),
        )
    }
}

/** The views a series is in: All, each of its categories (the default one without any) and their parents. */
private fun views(item: LibraryManga, parents: Map<Long, Long>): Set<Long> = buildSet {
    add(LibraryViews.ALL_ID)
    item.categories.ifEmpty { listOf(0L) }.forEach { category ->
        add(category)
        parents[category]?.let(::add)
    }
}

/** Each view's unread chapters and whether the global update skips it. Kept while shown. */
@Inject
@SingleIn(AppScope::class)
class LibraryLooks(
    getLibraryManga: GetLibraryManga,
    categoryParents: CategoryParents,
    preferences: LibraryPreferences,
) {
    val looks: StateFlow<ViewLooks> = combine(
        ChapterListCounts.library(HiddenSeries.library(getLibraryManga.subscribe())),
        categoryParents.observe(),
        preferences.unreadBadge.changes(),
        combine(preferences.updateCategories.changes(), preferences.updateCategoriesExclude.changes(), ::Pair),
    ) { library, parents, unreadBadge, (include, exclude) ->
        ViewLooks(
            unread = if (unreadBadge) unread(library, parents) else emptyMap(),
            included = include.mapNotNullTo(HashSet()) { it.toLongOrNull() },
            excluded = exclude.mapNotNullTo(HashSet()) { it.toLongOrNull() },
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(CoroutineScope(SupervisorJob()), SharingStarted.WhileSubscribed(5_000), ViewLooks())

    companion object {
        /** Each view's unread chapters, as the library's covers count them, each series once. */
        fun unread(library: List<LibraryManga>, parents: Map<Long, Long>): Map<Long, Long> {
            val sums = HashMap<Long, Long>()
            library.forEach { item ->
                if (item.unreadCount > 0) views(item, parents).forEach { sums.merge(it, item.unreadCount, Long::plus) }
            }
            return sums
        }
    }
}

@ContributesTo(AppScope::class)
interface LibraryLooksGraph {
    val libraryLooks: LibraryLooks
}
