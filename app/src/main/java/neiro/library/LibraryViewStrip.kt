package neiro.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import eu.kanade.presentation.category.visualName
import kotlinx.coroutines.flow.first
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Lock
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import neiro.ui.keepHorizontalSwipes
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The top of the library's list: a tile per top-level view (its image and marks, its name under it), the shown view's
 * subviews as pills when it has any, and the filters that are on as one chip. [count] gives a view's title count when
 * the library shows counts; [places] is where the rows start. A swipe moves the
 * strip ([stripModifier]) and what's under it ([pillsModifier]) apart; the rows centre their view once the header [leads]. Holding a tile or pill opens its menu ([ViewMenu]).
 */
@Composable
internal fun LibraryViewHeader(
    tree: List<ViewNode>,
    shown: Category,
    count: (Category) -> Int?,
    places: StripPlaces,
    modifier: Modifier = Modifier,
    stripModifier: Modifier = Modifier,
    pillsModifier: Modifier = Modifier,
    leads: () -> Boolean = { true },
) {
    val libraryViews = remember { LibraryViews.instance }
    val look = rememberViewLooks()
    val menu = rememberViewMenu()
    val unlocker = rememberViewUnlocker()
    val nodeIndex = tree.indexOfFirst { node ->
        node.view.id == shown.id || node.children.any { it.id == shown.id }
    }.coerceAtLeast(0)
    val node = tree.getOrNull(nodeIndex)
    Column(modifier.padding(bottom = 4.dp)) {
        val stripState = remember(places) { places.strip() }
        CenterSelected(stripState, nodeIndex, leads)
        LazyRow(
            modifier = stripModifier
                .tourTarget(TourTarget.LibraryViews)
                .keepHorizontalSwipes(),
            state = stripState,
            contentPadding = PaddingValues(horizontal = 6.dp),
        ) {
            items(tree, key = { it.view.id }) { item ->
                val name = viewName(item.view)
                ViewTile(
                    name = name,
                    look = look(item.view),
                    selected = item === node,
                    onClick = { unlocker.open(item.view, name) { libraryViews.select(item.view.id) } },
                    onLongClick = { unlocker.hold(item.view, name) { menu.open(item.view, ViewMenuPlace.Tile) } },
                ) { ViewMenu(menu, item.view, ViewMenuPlace.Tile) }
            }
        }
        Column(pillsModifier) {
            if (node != null) SubviewPills(node, shown, look, count, menu, unlocker, places = places, leads = leads)
            ActiveFiltersChip()
        }
    }
}

/**
 * [node]'s views as pills, All (the view itself) first, when it has subviews; nothing when it has none. Holding a pill
 * opens its view's menu in [menu]. Another view's pills drop in as the old ones fade; the row's height changes at once,
 * as the series glide to their places on their own.
 */
@Composable
internal fun SubviewPills(
    node: ViewNode,
    shown: Category,
    look: (Category) -> ViewLook,
    count: (Category) -> Int?,
    menu: ViewMenuHost,
    unlocker: ViewUnlocker,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp),
    places: StripPlaces? = null,
    leads: () -> Boolean = { true },
) {
    AnimatedContent(
        targetState = node,
        modifier = modifier,
        transitionSpec = {
            val enter = fadeIn(tween(PILLS_IN_MS, PILLS_DELAY_MS)) +
                slideInVertically(tween(PILLS_IN_MS, PILLS_DELAY_MS, FastOutSlowInEasing)) { -it / 2 }
            enter togetherWith fadeOut(tween(PILLS_OUT_MS)) using SizeTransform(clip = false) { _, _ -> snap() }
        },
        contentKey = { if (it.children.isEmpty()) null else it.view.id },
        label = "subviewPills",
    ) { PillRow(it, shown, look, count, menu, unlocker, contentPadding, places, leads) }
}

@Composable
private fun PillRow(
    node: ViewNode,
    shown: Category,
    look: (Category) -> ViewLook,
    count: (Category) -> Int?,
    menu: ViewMenuHost,
    unlocker: ViewUnlocker,
    contentPadding: PaddingValues,
    places: StripPlaces?,
    leads: () -> Boolean,
) {
    if (node.children.isEmpty()) return
    val libraryViews = remember { LibraryViews.instance }
    val views = listOf(node.view) + node.children
    val pillState = if (places == null) {
        rememberLazyListState()
    } else {
        remember(places, node.view.id) { places.pills(node.view.id) }
    }
    CenterSelected(pillState, views.indexOfFirst { it.id == shown.id }.coerceAtLeast(0), leads)
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .tourTarget(TourTarget.LibrarySubviews)
            .keepHorizontalSwipes(),
        state = pillState,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(views, key = { it.id }) { view ->
            val viewName = view.visualName
            val name = if (view === node.view) stringResource(MR.strings.all) else viewName
            val viewLook = look(view)
            SubviewPill(
                name = name,
                look = viewLook,
                count = count(view).takeUnless { viewLook.locked },
                selected = view.id == shown.id,
                onClick = { unlocker.open(view, viewName) { libraryViews.select(view.id) } },
                onLongClick = { unlocker.open(view, viewName) { menu.open(view, ViewMenuPlace.Pill) } },
            ) { ViewMenu(menu, view, ViewMenuPlace.Pill) }
        }
    }
}

/**
 * Scrolls [state] to bring item [index] into view, centred, when it isn't fully in view (clear of the row's padding at
 * either end), once the row has been laid out and [ready].
 */
@Composable
internal fun CenterSelected(state: LazyListState, index: Int, ready: () -> Boolean = { true }) {
    LaunchedEffect(index) {
        snapshotFlow(ready).first { it }
        val layout = snapshotFlow { state.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val end = layout.viewportEndOffset - layout.afterContentPadding
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (item != null && item.offset >= 0 && item.offset + item.size <= end) return@LaunchedEffect
        val viewport = layout.viewportEndOffset - layout.viewportStartOffset
        val size = item?.size ?: layout.visibleItemsInfo.map { it.size }.average().toInt()
        state.animateScrollToItem(index, scrollOffset = -(viewport - size) / 2)
        // Near the ends the row can't centre it; make sure it's whole
        val after = state.layoutInfo
        val placed = after.visibleItemsInfo.firstOrNull { it.index == index } ?: return@LaunchedEffect
        val overflow = placed.offset + placed.size - (after.viewportEndOffset - after.afterContentPadding)
        if (overflow > 0) state.animateScrollBy(overflow.toFloat())
    }
}

/**
 * A top-level view's tile: its image with its unread badge at the top start and its update mark at the bottom end,
 * both inside the image, so they never meet each other or the strip's edges. [menu] is the view's menu, anchored to
 * the tile.
 */
@Composable
internal fun ViewTile(
    name: String,
    look: ViewLook,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .width(TILE_WIDTH)
            .clip(RoundedCornerShape(16.dp))
            .semantics { this.selected = selected }
            .combinedClickable(role = Role.Tab, onClick = onClick, onLongClick = onLongClick)
            .padding(top = 8.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(TILE_SIZE)
                .then(
                    if (selected) {
                        Modifier.border(2.dp, colors.primary, RoundedCornerShape(TILE_CORNER + RING_GAP))
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Mosaic(look, size = TILE_SIZE - RING_GAP * 2, corner = TILE_CORNER)
            UnreadMark(look, Modifier.align(Alignment.TopStart).padding(RING_GAP + 2.dp))
            OpenedMark(look, size = 18.dp, modifier = Modifier.align(Alignment.TopEnd).padding(RING_GAP + 2.dp))
            UpdateMark(look, size = 18.dp, modifier = Modifier.align(Alignment.BottomEnd).padding(RING_GAP + 2.dp))
            menu()
        }
        Text(
            text = name,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 2.dp, end = 2.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A subview's pill: its image, its name (cut short when long), its count and marks (never cut). */
@Composable
private fun SubviewPill(
    name: String,
    look: ViewLook,
    count: Int?,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    menu: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.padding(top = 6.dp)) {
        Surface(
            modifier = Modifier
                .widthIn(max = PILL_MAX_WIDTH)
                .clip(CircleShape)
                .semantics { this.selected = selected }
                .combinedClickable(role = Role.Tab, onClick = onClick, onLongClick = onLongClick),
            shape = CircleShape,
            color = if (selected) colors.secondaryContainer else colors.surfaceContainerHigh,
            contentColor = if (selected) colors.onSecondaryContainer else colors.onSurface,
        ) {
            ViewLabel(name, look, count, Modifier.height(40.dp), markBackground = markOn(selected))
        }
        menu()
    }
}

/**
 * A mini image (ringed while the library update works through the view), a name that ellipsizes, an optional count
 * and the marks, as pills show a view. Everything but the name keeps its size.
 */
@Composable
private fun ViewLabel(name: String, look: ViewLook, count: Int?, modifier: Modifier, markBackground: Color) {
    Row(
        modifier = modifier.padding(start = 4.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Mosaic(look, size = 32.dp, corner = 16.dp)
            val progress = look.progress
            if (progress != null) {
                CircularProgressIndicator(
                    progress = { progress.coerceAtLeast(0.04f) },
                    modifier = Modifier.size(36.dp),
                    strokeWidth = 2.dp,
                    gapSize = 0.dp,
                    trackColor = Color.Transparent,
                )
            }
        }
        Text(
            text = name,
            modifier = Modifier
                .padding(start = 8.dp)
                .weight(1f, fill = false),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null) {
            Text(
                text = count.toString(),
                modifier = Modifier.padding(start = 6.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
        UnreadMark(look, Modifier.padding(start = 6.dp))
        OpenedMark(look, size = 18.dp, modifier = Modifier.padding(start = 6.dp))
        if (look.progress == null) {
            UpdateMark(look, size = 18.dp, modifier = Modifier.padding(start = 6.dp), background = markBackground)
        }
    }
}

/** A mark's disc on a pill: the colour of the other pill state, so it stands out from the pill. */
@Composable
private fun markOn(selected: Boolean): Color =
    if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.secondaryContainer

/**
 * The view shown, floating at the top once the strip has scrolled away, with its [count] as the pills show it;
 * [onClick] goes back to the strip.
 */
@Composable
internal fun ScrolledViewPill(
    name: String,
    look: ViewLook,
    count: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.widthIn(max = PILL_MAX_WIDTH),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
    ) {
        ViewLabel(
            name = name,
            look = look,
            count = count,
            modifier = Modifier.height(40.dp),
            markBackground = markOn(selected = false),
        )
    }
}

/** The filters that are on, as one chip: tap for the filter sheet, ✕ turns them all off. Nothing while none are. */
@Composable
internal fun ActiveFiltersChip() {
    val context = LocalContext.current
    val filters = remember { context.metroGraph<LibraryControlsGraph>().libraryFilters }
    val active by remember { filters.active() }.collectAsStateWithLifecycle(emptyList())
    if (active.isEmpty()) return
    val summary = active.map { filter ->
        when (val label = filter.label) {
            is FilterLabel.Res -> stringResource(label.res).let { name ->
                if (filter.excluded) {
                    stringResource(MR.strings.neiro_library_filter_not, name.replaceFirstChar { it.lowercase() })
                } else {
                    name
                }
            }
            is FilterLabel.Name -> if (filter.excluded) {
                stringResource(MR.strings.neiro_library_filter_not, label.name)
            } else {
                label.name
            }
        }
    }.joinToString(" · ")
    Surface(
        onClick = { LibraryChrome.actions?.onFilter?.invoke() },
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = summary,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = filters::clear, modifier = Modifier.size(36.dp)) {
                Icon(
                    MaterialSymbols.Rounded.Close,
                    contentDescription = stringResource(MR.strings.action_reset),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** A view's image in a square: its picture, or up to four covers, one filling it, more sharing it two by two. */
@Composable
internal fun Mosaic(look: ViewLook, size: Dp, corner: Dp) {
    val shape = RoundedCornerShape(corner)
    val covers = look.covers
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (look.locked) {
            Icon(
                MaterialSymbols.Rounded.Lock,
                contentDescription = stringResource(MR.strings.neiro_view_locked),
                modifier = Modifier.size(size / 2.5f),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Box
        }
        if (look.picture != null) {
            AsyncImage(
                model = look.picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size),
            )
            return@Box
        }
        if (covers.size == 1) {
            Cover(covers[0], Modifier.size(size))
            return@Box
        }
        val gap = 1.dp
        val cell = (size - gap) / 2
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            repeat(2) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(2) { column ->
                        val cover = covers.getOrNull(row * 2 + column)
                        if (cover != null) Cover(cover, Modifier.size(cell)) else Box(Modifier.size(cell))
                    }
                }
            }
        }
    }
}

@Composable
private fun Cover(cover: MangaCover, modifier: Modifier) {
    AsyncImage(model = cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

/** [view]'s name: All's, the default category's, or the category's own. */
@Composable
internal fun viewName(view: Category): String =
    if (view.id == LibraryViews.ALL_ID) stringResource(MR.strings.all) else view.visualName

private val TILE_WIDTH = 76.dp
private val TILE_SIZE = 64.dp
private val TILE_CORNER = 12.dp
private val RING_GAP = 4.dp
private val PILL_MAX_WIDTH = 240.dp
private const val PILLS_IN_MS = 180
private const val PILLS_DELAY_MS = 40
private const val PILLS_OUT_MS = 90
