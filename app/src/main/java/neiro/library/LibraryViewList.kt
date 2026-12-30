package neiro.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.zIndex
import eu.kanade.tachiyomi.ui.library.LibraryItem
import mihon.presentation.core.util.isTabletUi
import neiro.gestures.CoverAction
import neiro.gestures.GesturePreferences
import neiro.home.HomePreferences
import neiro.home.LocalBeside
import neiro.home.staysAtStart
import neiro.look.Hold
import neiro.look.LookMotion
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.windowWidth
import neiro.scroll.ScrollLabels
import neiro.scroll.libraryLabels
import neiro.tray.LibraryTray
import neiro.tray.Tray
import neiro.tray.TrayPlacing
import neiro.tray.TrayRows
import neiro.tray.TrayState
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.presentation.core.components.VerticalFastScroller
import tachiyomi.presentation.core.components.VerticalGridFastScroller
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.plus
import kotlin.math.roundToInt

/**
 * One view's series in the library's display mode, keyed by series, so a change of view shuffles them: series in both
 * views glide to their new places, the others go first and come last. While searching, [after] ends it.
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
    val shuffle = remember { ViewShuffle() }
    val motion = lookMotion
    // The view last shown survives leaving the screen, so coming back (from a series, another tab) keeps the place
    val shownView = rememberSaveable { mutableLongStateOf(viewId) }
    // In composition, for the series that enter with it; read unobserved, as it's written here
    if (Snapshot.withoutReadObservation { shownView.longValue } != viewId) {
        Snapshot.withoutReadObservation {
            val list = displayMode == LibraryDisplayMode.List
            tray?.clear()
            shuffle.start()
            if (list) listState.requestScrollToItem(0) else gridState.requestScrollToItem(0)
        }
        shownView.longValue = viewId
    }
    // What a search found is shown from its first on, not from where the list was
    var searched by rememberSaveable { mutableStateOf(search) }
    var sorted by remember { mutableStateOf(sort) }
    DisposableEffect(items) {
        val isList = displayMode == LibraryDisplayMode.List
        // The end of a search keeps to what it found
        if (search == searched) {
            val rows = TrayRows.of(if (isList) listState else gridState)
            val open = tray?.openId?.takeIf { id -> rows.shown.any { it.key == id } }
            if (open != null) {
                rows.staysInSight(items, open)
            } else {
                val isAtStart = if (isList) listState.staysAtStart() else gridState.staysAtStart()
                // A tray in the list counts as a place too
                val isPlain = sort == sorted && tray?.isThere != true
                if (!isAtStart && isPlain) rows.staysInSight(items)
            }
        }
        sorted = sort
        onDispose {}
    }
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
    LaunchedEffect(viewId) {
        withFrameNanos {}
        shuffle.end()
    }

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
    // What is under a tray goes down with its foot, on its layer
    val slide: (Int) -> Modifier = { at ->
        Modifier.graphicsLayer {
            translationX = shift()
            translationY = -unopened(open, at, tray?.span ?: 1, items.size)
        }
    }
    val inRoom = tray?.inRoom ?: Modifier
    // Read where the list is built, so the end of a way composes nothing else
    val hasEnd = { (tray?.room ?: 0) > 0 }
    val end: @Composable () -> Unit = {
        Spacer(Modifier.height(with(LocalDensity.current) { (tray?.room ?: 0).toDp() }))
    }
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
        LibraryColumn(listState, contentPadding + PaddingValues(bottom = 8.dp), labels, taps, inRoom) {
            withTrays(items.size, span = 1, open, { from, until ->
                itemsIndexed(
                    items = items.subList(from, until),
                    key = { _, it -> it.id },
                    contentType = { _, _ -> "library_list_item" },
                ) { at, it ->
                    val moved = shuffled(shuffle, motion, glides = tray?.isMoving != true)
                    cell(slide(from + at).then(moved).fillMaxWidth(), it)
                }
            }) { opened, at ->
                item(key = opened.key, contentType = TRAY) {
                    tray?.Content(opened, items[at], {
                        (grid.padding + LIST_COVER / 2).toPx()
                    }, grid.after, slide(at))
                }
            }
            if (items.isEmpty()) item(key = EMPTY_KEY) { Box(slide(0)) { empty() } }
            if (after != null) item(key = AFTER_KEY) { Box(slide(items.size)) { after() } }
            if (hasEnd()) item(key = TrayState.END) { end() }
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
        LibraryCovers(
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
            state = gridState,
            contentPadding = contentPadding + PaddingValues(grid.padding, GRID_TOP, grid.padding, grid.padding),
            top = contentPadding.calculateTopPadding(),
            between = grid.between,
            labels = labels,
            modifier = taps,
            inRoom = inRoom,
        ) {
            withTrays(items.size, span, open, { from, until ->
                itemsIndexed(
                    items = items.subList(from, until),
                    key = { _, it -> it.id },
                    contentType = { _, _ -> "library_grid_item" },
                ) { at, it ->
                    val moved = shuffled(shuffle, motion, glides = tray?.isMoving != true)
                    cell(slide(from + at).then(moved).padding(bottom = grid.after), it)
                }
            }) { opened, at ->
                item(key = opened.key, span = { GridItemSpan(maxLineSpan) }, contentType = TRAY) {
                    tray?.Content(
                        tray = opened,
                        item = items[at],
                        cover = { width -> grid.middle(at % span, span, width, this) },
                        gap = grid.after,
                        modifier = slide(at).edgeToEdge(grid.padding),
                    )
                }
            }
            val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
            if (items.isEmpty()) item(key = EMPTY_KEY, span = whole) { Box(slide(0)) { empty() } }
            if (after != null) item(key = AFTER_KEY, span = whole) { Box(slide(items.size)) { after() } }
            if (hasEnd()) item(key = TrayState.END, span = whole) { end() }
        }
    }
}

/** The list stays where it is as its series change places, also when its first one goes far away ([HeldOrder.anchor]). */
private fun TrayRows.staysInSight(items: List<LibraryItem>, open: Long? = null) {
    val seen = shown.filter { it.key is Long }
    val sorted = items.map { it.id }
    val stays = HeldOrder.anchor(seen.map { it.key as Long }, sorted, open) ?: return
    put(sorted.indexOf(stays), -seen.first { it.key == stays }.top)
}

/** Mihon's `FastScrollLazyColumn` with trays: [inRoom] goes on the list, not on its scroller. */
@Composable
private fun LibraryColumn(
    state: LazyListState,
    contentPadding: PaddingValues,
    labels: ScrollLabels,
    modifier: Modifier,
    inRoom: Modifier,
    content: LazyListScope.() -> Unit,
) = VerticalFastScroller(
    listState = state,
    modifier = Modifier.fillMaxSize().then(modifier),
    topContentPadding = contentPadding.calculateTopPadding(),
    endContentPadding = contentPadding.calculateEndPadding(LocalLayoutDirection.current),
    labels = labels,
) { LazyColumn(modifier = inRoom, state = state, contentPadding = contentPadding, content = content) }

/** As [LibraryColumn], in place of `FastScrollLazyVerticalGrid`. */
@Composable
private fun LibraryCovers(
    columns: GridCells,
    state: LazyGridState,
    contentPadding: PaddingValues,
    top: Dp,
    between: Dp,
    labels: ScrollLabels,
    modifier: Modifier,
    inRoom: Modifier,
    content: LazyGridScope.() -> Unit,
) = VerticalGridFastScroller(
    state = state,
    modifier = Modifier.fillMaxSize().then(modifier),
    topContentPadding = top,
    labels = labels,
) {
    LazyVerticalGrid(
        columns = columns,
        modifier = inRoom,
        state = state,
        contentPadding = contentPadding,
        // The space between rows is part of them, so a tray's height is all that comes with it
        horizontalArrangement = Arrangement.spacedBy(between),
        content = content,
    )
}

/** How far further up than in the list what is at [index] of [count] series is seen, for the [open] trays before it. */
private fun unopened(open: List<Pair<Tray<*>, Int>>, index: Int, span: Int, count: Int): Float {
    var sum = 0f
    open.fastForEach { (tray, at) -> if (TrayPlacing.after(at, span, count) <= index) sum += tray.unopened }
    return sum
}

/** A list item's part in the shuffle: it glides to its place, over those that enter, and fades when it leaves. */
@Composable
private fun LazyItemScope.shuffled(shuffle: ViewShuffle, motion: LookMotion, glides: Boolean): Modifier =
    Modifier
        .zIndex(remember { shuffle.layer })
        .animateItem(
            fadeInSpec = motion.comes.takeIf { shuffle.isOn },
            placementSpec = if (glides) motion.slide() else null,
            fadeOutSpec = motion.goes,
        )

/** A grid item's part in the shuffle, as [shuffled] for lists. */
@Composable
private fun LazyGridItemScope.shuffled(shuffle: ViewShuffle, motion: LookMotion, glides: Boolean): Modifier =
    Modifier
        .zIndex(remember { shuffle.layer })
        .animateItem(
            fadeInSpec = motion.comes.takeIf { shuffle.isOn },
            placementSpec = if (glides) motion.slide() else null,
            fadeOutSpec = motion.goes,
        )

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

/** A change of view, while the new one's series are built: only then do those that weren't in the last fade in. */
private class ViewShuffle {
    var isOn = false
        private set

    /** What is built from here on lies under what was there before. */
    var layer = 0f
        private set

    fun start() {
        isOn = true
        layer--
    }

    fun end() {
        isOn = false
    }
}
