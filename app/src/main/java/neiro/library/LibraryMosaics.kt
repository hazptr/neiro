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
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import java.io.File

/** What a view's tile or pill shows of it: an image ([covers] as a mosaic, or [picture]) and its marks. */
@Immutable
data class ViewLook(
    val covers: List<MangaCover> = emptyList(),
    val picture: File? = null,
    /** Unread chapters of the view's series, each series once; 0 with Mihon's unread badges off. */
    val unread: Long = 0,
    /** The running library update's progress over the view's series, while some are still to update. */
    val progress: Float? = null,
    /** Whether the global update leaves the view's own series out. */
    val paused: Boolean = false,
    /** Locked now ([ViewLocks]): a padlock instead of its image and marks. */
    val locked: Boolean = false,
    /** Its lock, open for this session: a small open padlock, or an eye for a hidden view shown. */
    val opened: ViewLock? = null,
)

/** Every view's image and badge, from the whole library (a search or filter leaves them alone). */
@Immutable
data class ViewLooks(
    val looks: Map<Long, ViewLook> = emptyMap(),
    /** The library, for the series a view may take its image from. */
    val library: List<LibraryManga> = emptyList(),
    /** The views' own images, as chosen (shown or not). */
    val images: Map<Long, ViewImage> = emptyMap(),
    /** Mihon's include and exclude sets for the global update, as Mihon's settings keep them. */
    val included: Set<Long> = emptySet(),
    val excluded: Set<Long> = emptySet(),
    val parents: Map<Long, Long> = emptyMap(),
) {
    /** [viewId]'s look, with the running update's [progress] (by view id). */
    fun of(viewId: Long, progress: Map<Long, Float>): ViewLook {
        val look = looks[viewId] ?: ViewLook()
        return look.copy(
            progress = progress[viewId],
            paused = viewId != LibraryViews.ALL_ID && LibraryViewUpdate.paused(viewId, included, excluded),
        )
    }

    /** The library series in [viewId] (All, a category, a parent with its children's), each once. */
    fun series(viewId: Long): List<LibraryManga> =
        if (viewId == LibraryViews.ALL_ID) library else library.filter { item -> viewId in views(item, parents) }
}

/** The views a series is in: All, each of its categories (the default one without any) and their parents. */
private fun views(item: LibraryManga, parents: Map<Long, Long>): Set<Long> = buildSet {
    add(LibraryViews.ALL_ID)
    item.categories.ifEmpty { listOf(0L) }.forEach { category ->
        add(category)
        parents[category]?.let(::add)
    }
}

/**
 * The look of each view's tile and pills: its own image ([ViewImages]) or a mosaic of its series read most recently
 * (then added most recently), its unread badge and whether the global update skips it. Kept while shown.
 */
@Inject
@SingleIn(AppScope::class)
class LibraryMosaics(
    getLibraryManga: GetLibraryManga,
    categoryParents: CategoryParents,
    viewImages: ViewImages,
    preferences: LibraryPreferences,
) {
    val looks: StateFlow<ViewLooks> = combine(
        ChapterListCounts.library(HiddenSeries.library(getLibraryManga.subscribe())),
        categoryParents.observe(),
        viewImages.observe(),
        preferences.unreadBadge.changes(),
        combine(preferences.updateCategories.changes(), preferences.updateCategoriesExclude.changes(), ::Pair),
    ) { library, parents, images, unreadBadge, (include, exclude) ->
        val included = include.mapNotNullTo(HashSet()) { it.toLongOrNull() }
        val excluded = exclude.mapNotNullTo(HashSet()) { it.toLongOrNull() }
        val mosaics = mosaics(library, parents)
        val unread = if (unreadBadge) unread(library, parents) else emptyMap()
        val ids = mosaics.keys + images.keys + unread.keys
        ViewLooks(
            looks = ids.associateWith { id ->
                art(images[id], mosaics[id].orEmpty(), library, viewImages::file).copy(unread = unread[id] ?: 0)
            },
            library = library,
            images = images,
            included = included,
            excluded = excluded,
            parents = parents,
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(CoroutineScope(SupervisorJob()), SharingStarted.WhileSubscribed(5_000), ViewLooks())

    companion object {
        const val COVERS = 4

        /**
         * Each view's first [COVERS] covers of [library], read most recently first: All's from every series, a
         * category's from its own series and, for a parent in [parents] (parent id by child id), its children's.
         * A series without categories is in the default category (0).
         */
        fun mosaics(library: List<LibraryManga>, parents: Map<Long, Long>): Map<Long, List<MangaCover>> {
            val order = compareByDescending<LibraryManga> { it.lastRead }.thenByDescending { it.manga.favoriteAt }
            val views = HashMap<Long, MutableList<MangaCover>>()
            library.sortedWith(order).forEach { item ->
                val cover = item.manga.asMangaCover()
                views(item, parents).forEach { view ->
                    val list = views.getOrPut(view) { ArrayList(COVERS) }
                    if (list.size < COVERS) list.add(cover)
                }
            }
            return views
        }

        /** Each view's unread chapters, as the library's covers count them, each series once. */
        fun unread(library: List<LibraryManga>, parents: Map<Long, Long>): Map<Long, Long> {
            val sums = HashMap<Long, Long>()
            library.forEach { item ->
                if (item.unreadCount > 0) views(item, parents).forEach { sums.merge(it, item.unreadCount, Long::plus) }
            }
            return sums
        }

        /**
         * A view's image: its own [image] when it can be shown (its series in [library], its picture a file, by name
         * from [file]), else the mosaic of [covers].
         */
        fun art(
            image: ViewImage?,
            covers: List<MangaCover>,
            library: List<LibraryManga>,
            file: (String) -> File,
        ): ViewLook {
            when (image) {
                is ViewImage.Series -> library.firstOrNull {
                    it.manga.source == image.source &&
                        it.manga.url == image.url
                }
                    ?.let { return ViewLook(covers = listOf(it.manga.asMangaCover())) }
                is ViewImage.Picture -> file(image.file).takeIf { it.isFile }?.let { return ViewLook(picture = it) }
                null -> Unit
            }
            return ViewLook(covers = covers)
        }
    }
}

@ContributesTo(AppScope::class)
interface LibraryMosaicsGraph {
    val libraryMosaics: LibraryMosaics
}
