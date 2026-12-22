package neiro.library

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import eu.kanade.presentation.library.components.DownloadsBadge
import eu.kanade.presentation.library.components.GlobalSearchItem
import eu.kanade.presentation.library.components.LanguageBadge
import eu.kanade.presentation.library.components.MangaComfortableGridItem
import eu.kanade.presentation.library.components.MangaCompactGridItem
import eu.kanade.presentation.library.components.MangaListItem
import eu.kanade.presentation.library.components.UnreadBadge
import eu.kanade.tachiyomi.ui.library.LibraryItem
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.util.plus

/**
 * One view's series in the library's display mode, keyed by series, so a change of view shuffles them ([ViewShuffle]):
 * series in both views glide to their new places, the others shrink away or grow in. [shift] moves everything but the
 * header sideways, for a swipe between views.
 */
@Composable
internal fun LibraryViewList(
    viewId: Long,
    items: List<LibraryItem>,
    displayMode: LibraryDisplayMode,
    columns: Int,
    contentPadding: PaddingValues,
    selection: Set<Long>,
    searchQuery: String?,
    gridState: LazyGridState,
    listState: LazyListState,
    header: @Composable (Modifier) -> Unit,
    empty: @Composable () -> Unit,
    onClick: (LibraryManga) -> Unit,
    onLongClick: (LibraryManga) -> Unit,
    onClickContinueReading: ((LibraryManga) -> Unit)?,
    onGlobalSearchClicked: () -> Unit,
    shift: () -> Float,
) {
    val slide = Modifier.graphicsLayer { translationX = shift() }
    val shuffle = remember { ViewShuffle() }
    val searching = !searchQuery.isNullOrEmpty()
    // The header comes first, then the global search row while searching: rows of their own before the series
    val offset = if (searching) 2 else 1
    // The view last shown survives leaving the screen, so coming back (from a series, another tab) keeps the place
    val shownView = rememberSaveable { mutableLongStateOf(viewId) }
    // Started in composition, so series entering are hidden from their first frame; read unobserved, as it's written here
    if (Snapshot.withoutReadObservation { shownView.longValue } != viewId) {
        Snapshot.withoutReadObservation {
            val list = displayMode == LibraryDisplayMode.List
            val first = if (list) listState.firstVisibleItemIndex else gridState.firstVisibleItemIndex
            val span = if (list) 1 else gridState.layoutInfo.maxSpan.coerceAtLeast(1)
            shuffle.start(items, first, span, offset)
            if (list) listState.requestScrollToItem(0) else gridState.requestScrollToItem(0)
        }
        shownView.longValue = viewId
    }
    shuffle.shown(items)
    LaunchedEffect(viewId) { shuffle.run() }

    val cell: @Composable (Modifier, LibraryItem) -> Unit = { modifier, libraryItem ->
        Box(modifier) {
            LibraryViewItem(libraryItem, displayMode, selection, onClick, onLongClick, onClickContinueReading)
        }
    }
    if (displayMode == LibraryDisplayMode.List) {
        FastScrollLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = contentPadding + PaddingValues(vertical = 8.dp),
        ) {
            item(key = HEADER_KEY, contentType = HEADER_KEY) { header(Modifier) }
            if (searching) {
                item(key = GLOBAL_SEARCH_KEY) {
                    GlobalSearchItem(
                        modifier = slide.fillMaxWidth(),
                        searchQuery = searchQuery,
                        onClick = onGlobalSearchClicked,
                    )
                }
            }
            itemsIndexed(items, key = { _, it -> it.id }, contentType = { _, _ -> "library_list_item" }) { i, it ->
                cell(slide.then(shuffled(shuffle, it.id, i)).fillMaxWidth(), it)
            }
            if (items.isEmpty()) item(key = EMPTY_KEY) { Box(slide) { empty() } }
        }
    } else {
        FastScrollLazyVerticalGrid(
            columns = if (columns == 0) GridCells.Adaptive(128.dp) else GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            state = gridState,
            contentPadding = contentPadding + PaddingValues(GRID_PADDING),
            verticalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridVerticalSpacer),
            horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
        ) {
            item(key = HEADER_KEY, span = { GridItemSpan(maxLineSpan) }, contentType = HEADER_KEY) {
                header(Modifier.edgeToEdge(GRID_PADDING))
            }
            if (searching) {
                item(key = GLOBAL_SEARCH_KEY, span = { GridItemSpan(maxLineSpan) }) {
                    GlobalSearchItem(modifier = slide, searchQuery = searchQuery, onClick = onGlobalSearchClicked)
                }
            }
            itemsIndexed(items, key = { _, it -> it.id }, contentType = { _, _ -> "library_grid_item" }) { i, it ->
                cell(slide.then(shuffled(shuffle, it.id, i)), it)
            }
            if (items.isEmpty()) item(key = EMPTY_KEY, span = { GridItemSpan(maxLineSpan) }) { Box(slide) { empty() } }
        }
    }
}

@Composable
private fun LibraryViewItem(
    libraryItem: LibraryItem,
    displayMode: LibraryDisplayMode,
    selection: Set<Long>,
    onClick: (LibraryManga) -> Unit,
    onLongClick: (LibraryManga) -> Unit,
    onClickContinueReading: ((LibraryManga) -> Unit)?,
) {
    val manga = libraryItem.libraryManga.manga
    val cover = MangaCover(
        mangaId = manga.id,
        sourceId = manga.source,
        isMangaFavorite = manga.favorite,
        url = manga.thumbnailUrl,
        lastModified = manga.coverLastModified,
    )
    val continueReading = if (onClickContinueReading != null && libraryItem.unreadCount > 0) {
        { onClickContinueReading(libraryItem.libraryManga) }
    } else {
        null
    }
    when (displayMode) {
        LibraryDisplayMode.List -> MangaListItem(
            isSelected = manga.id in selection,
            title = manga.title,
            coverData = cover,
            badge = {
                DownloadsBadge(count = libraryItem.badges.downloadCount)
                UnreadBadge(count = libraryItem.badges.unreadCount)
                LanguageBadge(isLocal = libraryItem.badges.isLocal, sourceLanguage = libraryItem.badges.sourceLanguage)
            },
            onLongClick = { onLongClick(libraryItem.libraryManga) },
            onClick = { onClick(libraryItem.libraryManga) },
            onClickContinueReading = continueReading,
        )
        LibraryDisplayMode.CompactGrid, LibraryDisplayMode.CoverOnlyGrid -> MangaCompactGridItem(
            isSelected = manga.id in selection,
            title = manga.title.takeIf { displayMode is LibraryDisplayMode.CompactGrid },
            coverData = cover,
            coverBadgeStart = {
                DownloadsBadge(count = libraryItem.badges.downloadCount)
                UnreadBadge(count = libraryItem.badges.unreadCount)
            },
            coverBadgeEnd = {
                LanguageBadge(isLocal = libraryItem.badges.isLocal, sourceLanguage = libraryItem.badges.sourceLanguage)
            },
            onLongClick = { onLongClick(libraryItem.libraryManga) },
            onClick = { onClick(libraryItem.libraryManga) },
            onClickContinueReading = continueReading,
        )
        LibraryDisplayMode.ComfortableGrid -> MangaComfortableGridItem(
            isSelected = manga.id in selection,
            title = manga.title,
            coverData = cover,
            coverBadgeStart = {
                DownloadsBadge(count = libraryItem.badges.downloadCount)
                UnreadBadge(count = libraryItem.badges.unreadCount)
            },
            coverBadgeEnd = {
                LanguageBadge(isLocal = libraryItem.badges.isLocal, sourceLanguage = libraryItem.badges.sourceLanguage)
            },
            onLongClick = { onLongClick(libraryItem.libraryManga) },
            onClick = { onClick(libraryItem.libraryManga) },
            onClickContinueReading = continueReading,
        )
    }
}

/** A list item's part in the shuffle: its placement glides, and it fades and scales when it enters or leaves. */
private fun LazyItemScope.shuffled(shuffle: ViewShuffle, id: Long, index: Int): Modifier {
    val delay = shuffle.delay(index)
    return Modifier
        .animateItem(
            fadeInSpec = null,
            placementSpec = tween(ViewShuffle.MOVE_MS, delay, FastOutSlowInEasing),
            fadeOutSpec = tween(ViewShuffle.FADE_MS, delay),
        )
        .graphicsLayer { shuffle.apply(this, id, delay) }
}

/** A grid item's part in the shuffle, as [shuffled] for lists. */
private fun LazyGridItemScope.shuffled(shuffle: ViewShuffle, id: Long, index: Int): Modifier {
    val delay = shuffle.delay(index)
    return Modifier
        .animateItem(
            fadeInSpec = null,
            placementSpec = tween<IntOffset>(ViewShuffle.MOVE_MS, delay, FastOutSlowInEasing),
            fadeOutSpec = tween(ViewShuffle.FADE_MS, delay),
        )
        .graphicsLayer { shuffle.apply(this, id, delay) }
}

/** Spreads the element [padding] past both sides, over the grid's own padding, so a row scrolls edge to edge. */
private fun Modifier.edgeToEdge(padding: Dp): Modifier = layout { measurable, constraints ->
    val extra = (padding * 2).roundToPx()
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

private const val GLOBAL_SEARCH_KEY = "neiro_global_search"
private const val HEADER_KEY = "neiro_view_header"
private const val EMPTY_KEY = "neiro_view_empty"
private val GRID_PADDING = 8.dp

/**
 * A change of view: series only in the new view grow and fade in, series only in the old one shrink (their fade is the
 * list's own), each starting [STAGGER_MS] after the row above it, counted from the first row in sight. One clock drives
 * them all, read only when drawing, so a large library animates without recomposing.
 */
@Stable
private class ViewShuffle {
    private val elapsed = mutableFloatStateOf(TOTAL_MS.toFloat())
    private var shown: Set<Long> = emptySet()
    private var entering: Set<Long> = emptySet()
    private var leaving: Set<Long> = emptySet()
    private var firstRow = 0
    private var span = 1
    private var fullRows = 0

    /**
     * Starts a change of view to [items], from what was shown, with [first] the list's item in sight first and
     * [fullRows] the list's items before the series, a row each.
     */
    fun start(items: List<LibraryItem>, first: Int, span: Int, fullRows: Int) {
        val next = items.mapTo(HashSet(items.size)) { it.id }
        // The first view shown just appears
        if (shown.isNotEmpty()) {
            entering = next - shown
            leaving = shown - next
            elapsed.floatValue = 0f
        }
        this.span = span
        this.fullRows = fullRows
        firstRow = if (first < fullRows) first else (first - fullRows) / span + fullRows
    }

    /** Notes the series shown now, for the next change of view. */
    fun shown(items: List<LibraryItem>) {
        shown = items.mapTo(HashSet(items.size)) { it.id }
    }

    /** Runs the change started, if any. */
    suspend fun run() {
        if (elapsed.floatValue >= TOTAL_MS) return
        animate(0f, TOTAL_MS.toFloat(), animationSpec = tween(TOTAL_MS, easing = LinearEasing)) { value, _ ->
            elapsed.floatValue = value
        }
        entering = emptySet()
        leaving = emptySet()
    }

    /** The delay of the series at [index] while a change runs (by its row in sight), else none. */
    fun delay(index: Int): Int {
        if (Snapshot.withoutReadObservation { elapsed.floatValue } >= TOTAL_MS) return 0
        val row = (index / span + fullRows - firstRow).coerceIn(0, MAX_ROWS)
        return row * STAGGER_MS
    }

    /** Scales and fades [layer], series [id]'s, as the change runs, starting after [delay]. */
    fun apply(layer: GraphicsLayerScope, id: Long, delay: Int) {
        val time = elapsed.floatValue
        val entering = id in entering
        if (!entering && id !in leaving) return
        val fraction = FastOutSlowInEasing.transform(((time - delay) / FADE_MS).coerceIn(0f, 1f))
        if (entering) {
            layer.alpha = fraction
            layer.scaleX = ENTER_SCALE + (1 - ENTER_SCALE) * fraction
        } else {
            layer.scaleX = 1 - (1 - LEAVE_SCALE) * fraction
        }
        layer.scaleY = layer.scaleX
    }

    companion object {
        const val FADE_MS = 200
        const val MOVE_MS = 220
        const val STAGGER_MS = 20
        private const val MAX_ROWS = 4
        private const val TOTAL_MS = MOVE_MS + MAX_ROWS * STAGGER_MS
        private const val ENTER_SCALE = 0.85f
        private const val LEAVE_SCALE = 0.8f
    }
}
