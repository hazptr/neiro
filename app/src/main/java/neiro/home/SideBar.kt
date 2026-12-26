package neiro.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import neiro.library.SideName
import neiro.library.SideTree
import neiro.library.SideViews
import neiro.library.viewName
import neiro.look.LookBar
import neiro.look.LookEasing
import neiro.look.SideSpot
import neiro.look.SideSpots
import neiro.look.SideStyle
import neiro.look.TabMark
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.lookColors

/**
 * The bar at the side of a wide window: the places as words resting on its foot, in the user's order, with the library's
 * views ([tree], null when they aren't here): under Library, or [atTop] while the library shows. They are the only part
 * that scrolls. One mark says where the user is.
 */
@Composable
internal fun SideBar(
    bar: LookBar,
    tree: SideTree?,
    atTop: Boolean,
    width: Dp,
    insets: WindowInsets = sideInsets(),
) {
    val style = appLook.sideStyle()
    val shown = bar.tabs[bar.selectedIndex]
    val isLibrary = shown == TopLevelRoute.Library
    val list = rememberLazyListState()
    val scroll = rememberScrollState()
    val rows = remember { SideRows() }
    val view = tree?.shown?.takeIf { isLibrary }
    val glide = remember(shown, view?.id) { SideGlide(rows.drawn) }
    LaunchedEffect(glide) { glide.run() }
    val direction = LocalLayoutDirection.current
    val spots: Density.() -> SideSpots = {
        val top = insets.getTop(this).toFloat()
        val target = if (view != null) rows.ofView(list, tree.index, this) else rows.ofPlace(shown)
        val mark = target?.let { glide.toward(it.moved(top - if (tree == null) scroll.value else 0)) }
        rows.drawn = mark
        val start = if (direction ==
            LayoutDirection.Ltr
        ) {
            insets.getLeft(this, direction)
        } else {
            insets.getRight(this, direction)
        }
        SideSpots(mark, start.toFloat())
    }
    Box(Modifier.fillMaxHeight().then(appLook.sideTrack(spots))) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(insets)
                .width(width)
                .fillMaxHeight()
                .then(if (tree == null) Modifier.verticalScroll(scroll) else Modifier)
                .selectableGroup(),
            verticalArrangement = Arrangement.Bottom,
        ) {
            val views: @Composable () -> Unit = {
                if (tree != null) {
                    SideViews(
                        tree = tree,
                        style = style,
                        isShown = isLibrary,
                        onOpenLibrary = { bar.onClick(TopLevelRoute.Library) },
                        state = list,
                        modifier = Modifier
                            .weight(1f, fill = atTop)
                            .onPlaced {
                                rows.listTop = it.positionInParent().y
                                rows.listHeight = it.size.height.toFloat()
                            },
                    )
                    Spacer(Modifier.size(8.dp))
                }
            }
            if (atTop && isLibrary) views()
            bar.tabs.forEach { tab ->
                key(tab) {
                    SidePlace(
                        bar = bar,
                        tab = tab,
                        style = style,
                        isShown = tab == shown,
                        view = view?.takeIf { tab == shown }?.let { viewName(it) },
                        modifier = Modifier.onPlaced {
                            val top = it.positionInParent().y
                            rows.places[tab] = Offset(top, top + it.size.height)
                        },
                    )
                    if (!atTop && tab == TopLevelRoute.Library) views()
                }
            }
        }
    }
}

/** The bar's width: with the library's views the same in every library, else what its longest place needs. */
@Composable
internal fun sideWidth(bar: LookBar, hasViews: Boolean): Dp {
    val density = LocalDensity.current
    val wide = WIDTH * (1 + (density.fontScale - 1).coerceAtLeast(0f) / 2)
    if (hasViews) return wide
    val measurer = rememberTextMeasurer()
    val style = appLook.sideStyle()
    val longest = bar.tabs.maxOf { tab ->
        val name = tab.options(false).title
        val mark = bar.mark(tab)
        val after = if (mark == null || mark.count == 0) "" else grouped(mark.count)
        val text = measurer.measure(name, appLook.fitted(style.place, name), maxLines = 1).size.width +
            measurer.measure(after, NEW, maxLines = 1).size.width
        with(density) { text.toDp() } + if (mark == null) 0.dp else MARK_GAP + DOT
    }
    return (longest + 30.dp).coerceIn(88.dp, wide)
}

/** Whether a window [height] high has room for the library's views beside [places] of them. */
@Composable
internal fun hasSideViews(height: Dp, places: Int): Boolean {
    val insets = sideInsets()
    val taken = with(LocalDensity.current) { (insets.getTop(this) + insets.getBottom(this)).toDp() }
    return height - taken - ROW * places >= ROW * 4
}

/** Clear of the screen's edges, and at the foot of its round corners. */
@Composable
private fun sideInsets(): WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)
    .union(WindowInsets(bottom = 28.dp))

@Composable
private fun SidePlace(
    bar: LookBar,
    tab: TopLevelRoute,
    style: SideStyle,
    isShown: Boolean,
    /** The library's view that has the mark in its place. */
    view: String?,
    modifier: Modifier,
) {
    val isMarked = isShown && view == null
    val mark = bar.mark(tab)
    val hold = bar.hold(tab)
    val toView = remember { BringIntoViewRequester() }
    LaunchedEffect(isMarked) { if (isMarked) toView.bringIntoView() }
    Row(
        modifier = modifier
            .bringIntoViewRequester(toView)
            .fillMaxWidth()
            .semantics {
                selected = isMarked
                if (view != null) stateDescription = view
            }
            .combinedClickable(
                role = Role.Tab,
                onLongClickLabel = hold?.label,
                onLongClick = hold?.run,
                onClick = { bar.onClick(tab) },
            )
            .heightIn(min = ROW)
            .padding(start = 16.dp, top = 4.dp, end = 12.dp, bottom = 4.dp)
            .wrapContentHeight(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = when {
            isMarked -> style.marked
            isShown -> style.here
            else -> style.placeColor
        }
        val name = Modifier.weight(1f, fill = false).alignBy(LastBaseline)
        SideName(tab.options(isShown).title, style.place, color, name)
        if (mark != null) {
            val markColor = if (isMarked) style.markedNew else lookColors.accent
            NewMark(mark, markColor, Modifier.alignBy(LastBaseline))
        }
    }
}

/** How many are new, or only that something is. */
@Composable
private fun NewMark(mark: TabMark, color: Color, onLine: Modifier) {
    if (mark.count == 0) {
        Box(Modifier.padding(start = MARK_GAP, bottom = 8.dp).size(DOT).background(color, CircleShape))
        return
    }
    Text(
        text = grouped(mark.count),
        modifier = onLine
            .padding(start = MARK_GAP)
            .semantics { mark.label?.let { contentDescription = it } },
        color = color,
        style = NEW,
        maxLines = 1,
        softWrap = false,
    )
}

/** Where the bar's rows are, in pixels from the list's top. */
@Stable
private class SideRows {
    /** From and to. */
    val places = mutableStateMapOf<TopLevelRoute, Offset>()
    var listTop by mutableFloatStateOf(0f)
    var listHeight by mutableFloatStateOf(0f)

    /** The mark as last drawn, where the next move starts. */
    var drawn: SideSpot? = null

    fun ofPlace(tab: TopLevelRoute): SideSpot? = places[tab]?.let { SideSpot(it.x, it.y, -ENDLESS, ENDLESS) }

    /** The view at [index]; at an end with nothing more to scroll to, the mark may reach over it. */
    fun ofView(list: LazyListState, index: Int, density: Density): SideSpot? {
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
        val over = with(density) { 32.dp.toPx() }
        val top = listTop + item.offset
        return SideSpot(
            top = top,
            foot = top + item.size,
            low = listTop - if (list.canScrollBackward) 0f else over,
            high = listTop + listHeight + if (list.canScrollForward) 0f else over,
        )
    }
}

private fun SideSpot.moved(by: Float) = SideSpot(top + by, foot + by, low + by, high + by)

/** The mark on its way from [from] to the row picked, wherever that scrolls meanwhile. */
private class SideGlide(private val from: SideSpot?) {
    private val part = Animatable(if (from == null) 1f else 0f)

    suspend fun run() {
        part.animateTo(1f, tween(240, easing = LookEasing))
    }

    fun toward(to: SideSpot): SideSpot = if (from == null || part.value == 1f) to else from.toward(to, part.value)
}

private val WIDTH = 128.dp
private val ROW = 48.dp
private val MARK_GAP = 6.dp
private val DOT = 8.dp
private val NEW = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight(650))
private const val ENDLESS = 100_000f
