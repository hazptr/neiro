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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.library.LibraryItem
import mihon.presentation.core.util.isTabletUi
import neiro.gestures.CoverAction
import neiro.gestures.GesturePreferences
import neiro.home.HomePreferences
import neiro.home.LocalBeside
import neiro.look.Hold
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.windowWidth
import neiro.scroll.libraryLabels
import neiro.tray.LibraryTray
import neiro.tray.Tray
import neiro.tray.TrayPlacing
import neiro.tray.TrayRows
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.plus
import kotlin.math.roundToInt

/**
 * One view's series in the library's display mode, keyed by series, so a change of view shuffles them ([ViewShuffle]):
 * series in both views glide to their new places, the others shrink away or grow in. While searching, [after] ends it.
 * [hasContinue] puts a button on the covers that reads on. [shift] moves it sideways, for a swipe between views.
 * [covered] is how much of it the header is over, in pixels.
 */
@Composable
internal fun LibraryViewList(
    viewId: Long,
    items: List<LibraryItem>,
    sort: LibrarySort.Type,
    displayMode: LibraryDisplayMode,
    columns: Int,
    contentPadding: PaddingValues,
    search: String?,
    selection: Set<Long>,
    gridState: LazyGridState,
    listState: LazyListState,
    empty: @Composable () -> Unit,
    after: (@Composable () -> Unit)?,
    onOpenPage: (Long) -> Unit,
    onToggle: (LibraryManga) -> Unit,
    onHold: (LibraryManga) -> Unit,
    hasContinue: Boolean,
    shift: () -> Float,
    covered: () -> Int,
    tray: LibraryTray? = null,
) {
    val slide = Modifier.graphicsLayer { translationX = shift() }
    val shuffle = remember { ViewShuffle() }
    // The view last shown survives leaving the screen, so coming back (from a series, another tab) keeps the place
    val shownView = rememberSaveable { mutableLongStateOf(viewId) }
    // Started in composition, so series entering are hidden from their first frame; read unobserved, as it's written here
    if (Snapshot.withoutReadObservation { shownView.longValue } != viewId) {
        Snapshot.withoutReadObservation {
            val list = displayMode == LibraryDisplayMode.List
            val first = if (list) listState.firstVisibleItemIndex else gridState.firstVisibleItemIndex
            tray?.clear()
            val span = if (list) 1 else gridState.layoutInfo.maxSpan.coerceAtLeast(1)
            shuffle.start(items, first, span)
            if (list) listState.requestScrollToItem(0) else gridState.requestScrollToItem(0)
        }
        shownView.longValue = viewId
    }
    // What a search found is shown from its first on, not from where the list was
    var searched by rememberSaveable { mutableStateOf(search) }
    LaunchedEffect(items) {
        if (search == searched) return@LaunchedEffect
        searched = search
        if (search.isNullOrEmpty()) return@LaunchedEffect
        tray?.clear()
        if (displayMode ==
            LibraryDisplayMode.List
        ) {
            listState.requestScrollToItem(0)
        } else {
            gridState.requestScrollToItem(0)
        }
    }
    shuffle.shown(items)
    LaunchedEffect(viewId) { shuffle.run() }

    val isList = displayMode == LibraryDisplayMode.List
    val grid = LibraryGrid.of(displayMode)
    val state = if (isList) listState else gridState
    val rows = remember(state) { TrayRows.of(state) }
    val selecting = selection.isNotEmpty()
    val shownItems = rememberUpdatedState(items)
    if (tray != null) LaunchedEffect(tray, rows) { tray.followSpan(rows) { shownItems.value } }
    val taps = tray?.taps(rows) ?: Modifier
    // The trays to draw, in the order of the list, with the place of their series in it
    val open = tray?.placed(items).orEmpty()
    val labels = libraryLabels(items, sort, open, covered)
    val focus = LocalFocusManager.current
    val beside = LocalBeside.current
    val coverToPage = HomePreferences.instance.libraryCoverToPage.collectAsState().value || beside != null
    val pickedHold by GesturePreferences.instance.holdCover.collectAsState()
    val held = CoverAction.held(pickedHold, selecting, displayMode.hasName)
    val heldLabel = stringResource(held.title)
    val mark = lookColors.ink
    val cell: @Composable (Modifier, LibraryItem) -> Unit = { modifier, item ->
        val series = item.libraryManga
        val toggle = { onToggle(series) }
        val page = { onOpenPage(series.manga.id) }
        val select = { onHold(series) }
        val read: () -> Unit = { tray?.read(series.manga.id) }
        val actions = CellActions(
            onOpen = if (selecting) {
                toggle
            } else if (coverToPage) {
                page
            } else {
                {
                    // The keyboard would be over it
                    focus.clearFocus()
                    tray?.tap(series, items, rows, grid.after) ?: Unit
                }
            },
            onPage = if (selecting) toggle else page,
            onSelect = select,
            hold = held.pick(select, page, read)?.let { Hold(heldLabel, it) },
            opensPage = coverToPage,
            onRead = read,
            onContinue = read.takeIf { hasContinue && item.unreadCount > 0 && !selecting },
            hasContinue = hasContinue,
        )
        val isOpen = beside?.open == series.manga.id
        Box(if (isOpen) modifier.openMark(mark) else modifier) {
            LibraryCell(
                item,
                displayMode,
                series.manga.id in selection,
                selecting,
                actions,
            )
        }
    }
    if (isList) {
        FastScrollLazyColumn(
            modifier = Modifier.fillMaxSize().then(taps),
            state = listState,
            contentPadding = contentPadding + PaddingValues(bottom = 8.dp),
            labels = labels,
        ) {
            withTrays(items.size, span = 1, open, { from, until ->
                itemsIndexed(
                    items = items.subList(from, until),
                    key = { _, it -> it.id },
                    contentType = { _, _ -> "library_list_item" },
                ) { i, it ->
                    val moved = shuffled(shuffle, it.id, from + i, glides = tray?.isMoving != true)
                    cell(slide.then(moved).fillMaxWidth(), it)
                }
            }) { opened, at ->
                item(key = opened.key, contentType = TRAY) {
                    tray?.Content(opened, items[at], {
                        (grid.padding + LIST_COVER / 2).toPx()
                    }, grid.after, slide)
                }
            }
            if (items.isEmpty()) item(key = EMPTY_KEY) { Box(slide) { empty() } }
            if (after != null) item(key = AFTER_KEY) { Box(slide) { after() } }
        }
    } else {
        val width = windowWidth()
        val place = remember { OpenPlace() }
        // The cover tapped stays at its height as the covers get another width
        if (place.isNew(width, beside?.open)) {
            Snapshot.withoutReadObservation { gridState.layoutInfo.visibleItemsInfo.find { it.key == place.id } }
                ?.let { gridState.requestScrollToItem(it.index, -it.offset.y) }
        }
        // Not read from the layout where the list is built: that changes with every frame, and the list with it
        val span = tray?.span ?: 1
        FastScrollLazyVerticalGrid(
            columns = if (columns ==
                0
            ) {
                // Beside a series a little less, or a column goes for a few pixels
                GridCells.Adaptive(if (beside?.open != null) grid.cover * 0.94f else grid.cover)
            } else {
                GridCells.Fixed(
                    if (beside?.open !=
                        null
                    ) {
                        (columns * 0.64f).roundToInt().coerceAtLeast(1)
                    } else {
                        columns
                    },
                )
            },
            modifier = Modifier.fillMaxSize().then(taps),
            state = gridState,
            contentPadding = contentPadding + PaddingValues(grid.padding, GRID_TOP, grid.padding, grid.padding),
            topContentPadding = contentPadding.calculateTopPadding(),
            labels = labels,
            // The space between rows is part of them, so a tray can open from nothing
            horizontalArrangement = Arrangement.spacedBy(grid.between),
        ) {
            withTrays(items.size, span, open, { from, until ->
                itemsIndexed(
                    items = items.subList(from, until),
                    key = { _, it -> it.id },
                    contentType = { _, _ -> "library_grid_item" },
                ) { i, it ->
                    val moved = shuffled(shuffle, it.id, from + i, glides = tray?.isMoving != true)
                    cell(slide.then(moved).padding(bottom = grid.after), it)
                }
            }) { opened, at ->
                item(key = opened.key, span = { GridItemSpan(maxLineSpan) }, contentType = TRAY) {
                    tray?.Content(
                        tray = opened,
                        item = items[at],
                        cover = { width -> grid.middle(at % span, span, width, this) },
                        gap = grid.after,
                        modifier = slide.edgeToEdge(grid.padding),
                    )
                }
            }
            val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            if (items.isEmpty()) item(key = EMPTY_KEY, span = whole) { Box(slide) { empty() } }
            if (after != null) item(key = AFTER_KEY, span = whole) { Box(slide) { after() } }
        }
    }
}

/** A list item's part in the shuffle: its placement glides, and it fades and scales when it enters or leaves. */
private fun LazyItemScope.shuffled(shuffle: ViewShuffle, id: Long, index: Int, glides: Boolean): Modifier {
    val delay = shuffle.delay(index)
    return Modifier
        .animateItem(
            fadeInSpec = null,
            placementSpec = if (glides) tween<IntOffset>(ViewShuffle.MOVE_MS, delay, FastOutSlowInEasing) else null,
            fadeOutSpec = tween(ViewShuffle.FADE_MS, delay),
        )
        .graphicsLayer { shuffle.apply(this, id, delay) }
}

/** A grid item's part in the shuffle, as [shuffled] for lists. */
private fun LazyGridItemScope.shuffled(shuffle: ViewShuffle, id: Long, index: Int, glides: Boolean): Modifier {
    val delay = shuffle.delay(index)
    return Modifier
        .animateItem(
            fadeInSpec = null,
            placementSpec = if (glides) tween<IntOffset>(ViewShuffle.MOVE_MS, delay, FastOutSlowInEasing) else null,
            fadeOutSpec = tween(ViewShuffle.FADE_MS, delay),
        )
        .graphicsLayer { shuffle.apply(this, id, delay) }
}

/** [count] series in runs of [series], with a [tray] after the row, [span] across, of each one that is [open]. */
internal inline fun <T> withTrays(
    count: Int,
    span: Int,
    open: List<Pair<Tray<T>, Int>>,
    series: (from: Int, until: Int) -> Unit,
    tray: (Tray<T>, at: Int) -> Unit,
) {
    var from = 0
    open.forEach { (opened, at) ->
        val until = TrayPlacing.after(at, span, count)
        // Two under one row, as one closes for the other
        if (until > from) series(from, until)
        from = until
        tray(opened, at)
    }
    if (count > from) series(from, count)
}

/** The middle of the cover in [column] of [span], in pixels from the start of a list [width] wide. */
internal fun LibraryGrid.middle(column: Int, span: Int, width: Float, density: Density): Float = with(density) {
    val between = between.toPx()
    val cell = (width - padding.toPx() * 2 - between * (span - 1)) / span
    padding.toPx() + (cell + between) * column + cell / 2
}

/** Spreads the element [padding] past both sides, over the grid's own padding, so a row scrolls edge to edge. */
internal fun Modifier.edgeToEdge(padding: Dp): Modifier = layout { measurable, constraints ->
    val extra = (padding * 2).roundToPx()
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/** Which series was beside the list last, and how wide that was then. */
private class OpenPlace {
    var id: Long? = null
        private set
    private var width: Dp? = null

    /** Notes both; true when the width is another one. */
    fun isNew(width: Dp, open: Long?): Boolean {
        if (open != null) id = open
        return (this.width != null && this.width != width).also { this.width = width }
    }
}

/** Round the series that is open beside the list. */
private fun Modifier.openMark(color: Color): Modifier = drawWithContent {
    drawContent()
    val line = 3.dp.toPx()
    val round = CornerRadius(6.dp.toPx())
    drawRoundRect(color, Offset(-line, -line), Size(size.width + line * 2, size.height + line), round, Stroke(line))
}

/** [padding] is at the sides and [after] under each row; [cover] is how narrow a cover may get when the app counts the columns. */
internal class LibraryGrid(val padding: Dp, val between: Dp, val after: Dp, val cover: Dp) {
    companion object {
        @Composable
        fun of(displayMode: LibraryDisplayMode): LibraryGrid {
            val look = appLook
            // Three in a row on any phone, five on a small tablet
            val cover = if (isTabletUi()) 128.dp else 96.dp
            return when (displayMode) {
                LibraryDisplayMode.List -> LibraryGrid(look.margin, 0.dp, 0.dp, cover)
                LibraryDisplayMode.ComfortableGrid -> LibraryGrid(look.margin, look.gap, 12.dp, cover)
                else -> LibraryGrid(look.margin, 8.dp, 8.dp, cover)
            }
        }
    }
}

private const val EMPTY_KEY = "neiro_view_empty"
private const val AFTER_KEY = "neiro_view_after"
private const val TRAY = "neiro_tray"

/** Where the first cover of the list starts too. */
private val GRID_TOP = 8.dp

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

    /** Starts a change of view to [items], from what was shown, with [first] the list's item in sight first. */
    fun start(items: List<LibraryItem>, first: Int, span: Int) {
        val next = items.mapTo(HashSet(items.size)) { it.id }
        // The first view shown just appears
        if (shown.isNotEmpty()) {
            entering = next - shown
            leaving = shown - next
            elapsed.floatValue = 0f
        }
        this.span = span
        firstRow = first / span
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
        val row = (index / span - firstRow).coerceIn(0, MAX_ROWS)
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
