package neiro.library

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import neiro.look.SideStyle
import neiro.look.appLook
import neiro.look.grouped
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The library's top-level views stand at the window's side ([SideViews]), not in its header. */
internal val LocalViewsAtSide = compositionLocalOf { false }

/** What the library lists while it shows: how many series of a view, and whether a search or filter [narrowed] them. */
internal class LibraryListed(val narrowed: Boolean, val count: (Category) -> Int?) {

    companion object {
        var current by mutableStateOf<LibraryListed?>(null)
            private set

        /** For as long as the library is there. */
        @Composable
        fun Publish(narrowed: Boolean, count: (Category) -> Int?) = DisposableEffect(narrowed, count) {
            val listed = LibraryListed(narrowed, count)
            current = listed
            onDispose { if (current === listed) current = null }
        }
    }
}

/** The top-level views the bar at the side has: [nodes], the library showing the one at [index]. */
@Immutable
internal class SideTree(val nodes: List<ViewNode>, val index: Int) {
    val shown: Category? get() = nodes.getOrNull(index)?.view
}

/** The library's views as they are stored. Its own state would keep its pipeline running under another tab. */
@Composable
internal fun rememberSideTree(): SideTree {
    val libraryViews = remember { LibraryViews.instance }
    val selected by libraryViews.selected.collectAsStateWithLifecycle()
    val (views, nesting) = libraryViews.currentViews
        .collectAsStateWithLifecycle(libraryViews.views.value to libraryViews.nesting.value).value
    val withoutTile by remember { libraryViews.withoutTile }
        .collectAsStateWithLifecycle(remember { libraryViews.withoutTileNow })
    return remember(views, nesting, withoutTile, selected) {
        val tree = LibraryViews.tiles(LibraryViews.tree(views, nesting), withoutTile, selected)
        // For a view that is gone the library shows the first
        SideTree(tree, tree.indexOfFirst { it.holds(selected) }.coerceAtLeast(0))
    }
}

/**
 * The library's top-level views as words under each other. One opens the library on itself ([onOpenLibrary]
 * when another tab shows); the library [isShown] or not.
 */
@Composable
internal fun SideViews(
    tree: SideTree,
    style: SideStyle,
    isShown: Boolean,
    onOpenLibrary: () -> Unit,
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    val listed = LibraryListed.current?.takeIf { isShown && it.narrowed }
    val looks = rememberViewLooks()
    val unread = rememberUnread(looks)
    val switcher = ViewSwitcher(looks, rememberViewMenu(), rememberViewUnlocker())
    CenterSelected(state, tree.index)
    LazyColumn(modifier.fadingEnds(state), state) {
        items(tree.nodes, key = { it.view.id }) { node ->
            SideView(
                view = node.view,
                style = style,
                isMarked = isShown && node.view.id == tree.shown?.id,
                found = listed?.count?.invoke(node.view),
                unread = unread(node.view),
                switcher = switcher,
                onPicked = {
                    LibraryViews.instance.select(node.view.id)
                    if (!isShown) onOpenLibrary()
                },
            )
        }
    }
}

/** [found] is how many of its series a search or filter leaves, null without one. */
@Composable
private fun SideView(
    view: Category,
    style: SideStyle,
    isMarked: Boolean,
    found: Int?,
    unread: Long,
    switcher: ViewSwitcher,
    onPicked: () -> Unit,
) {
    val name = viewName(view)
    val look = switcher.look(view)
    val isOpened = look.opened != null
    val onHold = { switcher.unlocker.hold(view, name) { switcher.menu.open(view, ViewMenuPlace.Side) } }
    val countColor = if (isMarked) style.markedCount else style.viewColor
    Box(
        Modifier
            .fillMaxWidth()
            .semantics { selected = isMarked }
            .combinedClickable(
                role = Role.Tab,
                onLongClick = onHold,
                onClick = { switcher.unlocker.open(view, name, onPicked) },
            ),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(start = 16.dp, top = 8.dp, end = if (isOpened) OPENED_MARK else 10.dp, bottom = 8.dp)
                // As high as the name, for the number to stand on its line
                .wrapContentHeight(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = if (isMarked) style.marked else style.viewColor
            SideName(name, style.view, color, Modifier.weight(1f, fill = false).alignBy(LastBaseline))
            ViewMarks(look, Modifier, countColor)
            val count = found?.toLong() ?: unread.takeIf { it > 0 }
            if (count != null && !look.locked && !isOpened && look.progress == null) {
                val says = "${grouped(count.toInt())} ${stringResource(MR.strings.unread).lowercase()}"
                Text(
                    text = short(count),
                    modifier = Modifier
                        .alignBy(LastBaseline)
                        .then(if (found == null) Modifier.semantics { contentDescription = says } else Modifier),
                    color = countColor,
                    style = style.count,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (isOpened) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                OpenedMark(view, switcher, onHold, countColor, Modifier.fillMaxHeight())
            }
        }
        Box(Modifier.align(Alignment.TopEnd)) { ViewMenu(switcher.menu, view, ViewMenuPlace.Side) }
    }
}

/** From ten thousand on in thousands. */
internal fun short(count: Long): String = if (count <
    10_000
) {
    grouped(count.toInt())
} else {
    "${grouped((count / 1000).toInt())}K"
}

/** On two lines, small enough that no word of it breaks. */
@Composable
internal fun SideName(name: String, style: TextStyle, color: Color, modifier: Modifier) {
    val full = appLook.fitted(style, name)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth
        val fitted = remember(name, full, room) {
            val longest = name.split(' ').maxOf { measurer.measure(it, full, softWrap = false).size.width }
            full.smaller((room.toFloat() / longest.coerceAtLeast(1)).coerceIn(LEAST_SIZE, 1f))
        }
        Text(text = name, color = color, style = fitted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun TextStyle.smaller(by: Float) = if (by == 1f) this else copy(fontSize = fontSize * (by * 0.98f))

/** Fades the list out at an end with more behind it. */
private fun Modifier.fadingEnds(state: LazyListState): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val high = 28.dp.toPx()
        if (state.canScrollBackward) {
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, high),
                size = Size(size.width, high),
                blendMode = BlendMode.DstIn,
            )
        }
        if (state.canScrollForward) {
            val from = size.height - high
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), from, size.height),
                topLeft = Offset(0f, from),
                size = Size(size.width, high),
                blendMode = BlendMode.DstIn,
            )
        }
    }

/** Scrolls to item [index], centred, when it isn't fully in view. */
@Composable
private fun CenterSelected(state: LazyListState, index: Int) {
    var isOpening by remember { mutableStateOf(true) }
    LaunchedEffect(index) {
        val opening = isOpening
        isOpening = false
        val layout = snapshotFlow { state.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val end = layout.viewportEndOffset - layout.afterContentPadding
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (item != null && item.offset >= 0 && item.offset + item.size <= end) return@LaunchedEffect
        val viewport = layout.viewportEndOffset - layout.viewportStartOffset
        val size = item?.size ?: layout.visibleItemsInfo.map { it.size }.average().toInt()
        val above = -(viewport - size) / 2
        if (opening) state.scrollToItem(index, above) else state.animateScrollToItem(index, above)
        // Near the ends it can't be centred; make sure it's whole
        val after = state.layoutInfo
        val placed = after.visibleItemsInfo.firstOrNull { it.index == index } ?: return@LaunchedEffect
        val overflow = placed.offset + placed.size - (after.viewportEndOffset - after.afterContentPadding)
        if (overflow > 0) state.animateScrollBy(overflow.toFloat())
    }
}

private const val LEAST_SIZE = 0.7f
