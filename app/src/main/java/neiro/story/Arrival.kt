package neiro.story

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import neiro.look.ArrivalBars
import neiro.look.PictureEdge
import neiro.look.Rail
import neiro.look.SeriesOpening
import neiro.look.SeriesOpening.FRAME_MS
import neiro.look.SeriesOpening.SLOW_FRAME_MS
import neiro.look.appLook
import neiro.look.fromStart
import neiro.look.hasColumns
import neiro.uploads.RAIL
import tachiyomi.presentation.core.components.TwoPanelBox
import kotlin.math.exp

/** What one column of the page has. */
internal enum class ArrivalColumn { WHOLE, SERIES, CHAPTERS }

/**
 * How the page of a series that was opened from its cover fills in once it is in its place: piece by piece, at most one
 * in a frame, behind an edge that goes down over the bars standing there since the opening's first frame.
 */
@Stable
internal class Arrival(isIn: Boolean) {
    /** What is built: the series, what is above the chapters, rows a few at a time until the screen is full, the rest. */
    var pieces by mutableIntStateOf(if (isIn) ALL else 0)
        private set

    /** Whether nothing of the bars is left. */
    var isIn by mutableStateOf(isIn)
        private set

    /** Whether the source has yet to say which chapters there are. */
    var isWaiting = false

    private val edges = ArrivalColumn.entries.map { Edge() }
    private var items = 0

    /** How many of the chapters' rows there are. */
    val rows: Int get() = if (pieces == ALL) ALL else (pieces - ABOVE).coerceAtLeast(0) * ROWS

    /** Whether the page's own cover is all there under the one that flew in. */
    val isCoverIn: Boolean
        get() = isIn || edges.any { it.isUsed && it.cover > 0 && it.at >= it.cover + it.reach }

    fun edge(column: ArrivalColumn): Edge = edges[column.ordinal]

    /** Starts with the series. */
    fun start() {
        if (pieces == 0) pieces = SERIES
    }

    /** All the rest at once. */
    fun finish() {
        pieces = ALL
    }

    /** The next piece; [items] are in the list now, which fill the screen or not. */
    fun next(items: Int, isFull: Boolean) {
        when {
            pieces == ALL || (isWaiting && pieces == ABOVE) -> return
            pieces > ABOVE && (isFull || items == this.items) -> pieces = ALL
            else -> pieces++
        }
        this.items = items
    }

    suspend fun run(isStill: Boolean, list: () -> LazyListState?, pane: () -> ScrollState?) {
        if (isIn) return
        snapshotFlow { pieces }.first { it > 0 }
        if (isStill) {
            finish()
            isIn = true
        }
        var last = 0L
        while (!isIn) {
            withFrameNanos { now ->
                // A frame that builds may take long: nothing of the way is skipped
                val millis = if (last == 0L) FRAME_MS else ((now - last) / 1e6f).coerceAtMost(SLOW_FRAME_MS)
                last = now
                step(millis, list(), pane())
            }
        }
    }

    private fun step(millis: Float, list: LazyListState?, pane: ScrollState?) {
        val layout = list?.layoutInfo ?: return
        val high = layout.viewportSize.height.toFloat()
        val foot = layout.visibleItemsInfo.lastOrNull()?.run { offset + size - layout.viewportStartOffset }?.toFloat()
        next(layout.totalItemsCount, isFull = foot != null && foot >= high)
        val isAll = pieces == ALL
        val isScrolledOff = list.firstVisibleItemIndex > 0
        val scrolled = if (isScrolledOff) 0 else list.firstVisibleItemScrollOffset
        val way = (if (isAll) high else foot ?: 0f) + scrolled
        val isThere = if (pane == null) {
            edge(ArrivalColumn.WHOLE).go(way, millis)
        } else {
            val isSeriesThere = edge(ArrivalColumn.SERIES).go((pane.viewportSize + pane.value).toFloat(), millis)
            edge(ArrivalColumn.CHAPTERS).go(way, millis) && isSeriesThere
        }
        if (isAll && (isThere || isScrolledOff)) isIn = true
    }

    /** What is over it is there; what is under it still bars. */
    @Stable
    class Edge {
        var at by mutableFloatStateOf(0f)
            private set
        var goal = 0f
            private set
        private var top = 0f
        private var pace = 1f
        private var least = 1f
        var cover = 0f
            private set
        var reach = 0f
            private set
        val isUsed: Boolean get() = at > 0

        /** Of a column whose bars start at [top], with the foot of the series' cover at [cover]; [least] for a millisecond. */
        fun place(top: Float, cover: Float, reach: Float, pace: Float, least: Float) {
            this.top = top
            this.least = least
            this.cover = cover
            this.reach = reach
            this.pace = pace
        }

        /** On to [foot]; whether it is there. */
        fun go(foot: Float, millis: Float): Boolean {
            goal = foot + reach
            val from = maxOf(at, top)
            val gap = goal - from
            if (gap > 0) at = from + minOf(gap, maxOf(gap * (1 - exp(-millis / pace)), least * millis))
            return at >= goal
        }
    }

    companion object {
        const val SERIES = 1
        const val ABOVE = 2
        const val ALL = Int.MAX_VALUE

        /** The rows of a piece. */
        private const val ROWS = 2
    }
}

/** On a [column] of the page: its bars, and the edge that takes them away. */
@Composable
internal fun Modifier.arrives(
    arrival: Arrival,
    column: ArrivalColumn,
    hasBanner: Boolean,
    isAtEnd: Boolean = false,
    color: () -> Color = { Color.Unspecified },
    scrolled: () -> Float = { 0f },
): Modifier {
    if (remember(arrival) { arrival.isIn }) return this
    val look = appLook
    val part = look.arrival()
    val clock = clockHeight()
    val names = look.uploadStart(Rail(above = false, below = false, isAtEnd = true)) +
        if (isAtEnd) 0.dp else look.railRoom
    val foot = with(LocalWindowInfo.current) { containerSize.height.toFloat() }
    return drawWithCache {
        val picture = COVER_TOP + look.headerPicture
        // The banner is over both columns, whose own cuts are steeper
        val cut = if (column ==
            ArrivalColumn.WHOLE
        ) {
            0.dp
        } else {
            look.pictureCut(PictureEdge.HEADER, size.width.toDp()) / 2
        }
        val top = when {
            hasBanner -> clock + picture + cut
            column == ArrivalColumn.CHAPTERS -> clock
            else -> clock + picture - LIFTED
        }
        val edge = arrival.edge(column)
        edge.place(
            top = top.toPx(),
            cover = if (column == ArrivalColumn.CHAPTERS) 0f else (clock + COVER_TOP + HEADER_COVER * 1.5f).toPx(),
            reach = with(part) { reach(size.width) },
            pace = part.pace,
            least = LEAST.toPx(),
        )
        val sheet =
            barsOf(column, size.width.toDp(), foot.toDp(), look.margin, names, top, clock + COVER_TOP, hasBanner)
        val x = (look.margin + RAIL).toPx()
        val line = sheet.rows?.let { Offset(if (isAtEnd) size.width - x else x, it.toPx()) }
        onDrawWithContent {
            drawContent()
            if (arrival.isIn) return@onDrawWithContent
            val at = maxOf(edge.at, top.toPx())
            val gone = scrolled()
            val bars = ArrivalBars(
                bars = sheet.bars,
                top = top.toPx(),
                foot = foot + gone,
                way = edge.goal - edge.at,
                line = line,
                color = color().takeIf { it.isSpecified } ?: SeriesOpening.setting.color,
            )
            translate(top = -gone) { fromStart { with(part) { waits(at, bars) } } }
        }
    }
}

/** Where the bars of a column are; its [rows] start there. */
private class Sheet(val bars: List<Rect>, val rows: Dp?)

private fun Density.barsOf(
    column: ArrivalColumn,
    width: Dp,
    foot: Dp,
    margin: Dp,
    names: Dp,
    top: Dp,
    cover: Dp,
    hasBanner: Boolean,
): Sheet {
    val bars = mutableListOf<Rect>()
    fun bar(x: Dp, y: Dp, wide: Dp, high: Dp) {
        bars += Rect(Offset(x.toPx(), y.toPx()), Size(wide.toPx(), high.toPx()))
    }
    var y = top
    if (column != ArrivalColumn.CHAPTERS) {
        val beside = margin + HEADER_COVER + 16.dp
        val room = width - beside - margin
        val lift = if (hasBanner) 0.dp else LIFTED
        bar(beside, cover + 118.dp - lift, room * 0.72f, 24.dp)
        bar(beside, cover + 156.dp - lift, room * 0.45f, 12.dp)
        bar(beside, cover + 180.dp - lift, room * 0.6f, 12.dp)
        val all = width - margin * 2
        bar(margin, cover + 214.dp, all * 0.7f, 12.dp)
        y = cover + 242.dp
        repeat(if (column == ArrivalColumn.SERIES) 2 else 1) {
            listOf(1f, 0.96f, 1f, 0.58f).forEach {
                bar(margin, y, all * it, 12.dp)
                y += 20.dp * fontScale
            }
        }
    }
    if (column == ArrivalColumn.SERIES) return Sheet(bars, null)
    bar(margin, y + 16.dp, (width - margin * 2) * 0.38f, 16.dp)
    bar(width - margin - 48.dp, y + 18.dp, 48.dp, 12.dp)
    y += 48.dp
    val rows = y
    var row = 0
    while (y < foot) {
        val room = width - names - margin
        bar(names - 8.dp - 38.dp, y + 20.dp, 28.dp, 16.dp)
        bar(names, y + 14.dp, room * NAMES[row++ % NAMES.size], 12.dp)
        bar(names, y + 34.dp, room * 0.22f, 8.dp)
        y += 56.dp * fontScale
    }
    return Sheet(bars, rows)
}

/** The page before anything is known of its series. */
@Composable
fun StoryWaits() {
    val arrival = remember { Arrival(isIn = false) }
    val move = SeriesOpening.move
    val hasBanner by produceState(move?.hasBanner == true, move?.page) {
        if (move != null) value = SeriesOpening.setting.hasBanner(move.page.mangaId)
    }

    @Composable
    fun Bars(column: ArrivalColumn) = Spacer(Modifier.fillMaxSize().arrives(arrival, column, hasBanner))
    Box(Modifier.fillMaxSize().progressSemantics()) {
        if (hasColumns()) {
            TwoPanelBox({ Bars(ArrivalColumn.SERIES) }, { Bars(ArrivalColumn.CHAPTERS) })
        } else {
            Bars(ArrivalColumn.WHOLE)
        }
    }
}

/** How much higher the names are without a banner. */
private val LIFTED = 34.dp

/** What the edge goes in a millisecond at least. */
private val LEAST = 0.6.dp
private val NAMES = listOf(0.62f, 0.48f, 0.7f, 0.54f, 0.4f)
