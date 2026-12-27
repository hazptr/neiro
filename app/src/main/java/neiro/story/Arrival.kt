package neiro.story

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import neiro.look.PictureEdge
import neiro.look.Rail
import neiro.look.SeriesOpening
import neiro.look.SeriesOpening.SLOW_FRAME_MS
import neiro.look.appLook
import neiro.look.fromStart
import neiro.look.hasColumns
import neiro.uploads.RAIL
import tachiyomi.presentation.core.components.TwoPanelBox

/** What one column of the page has. */
internal enum class ArrivalColumn { WHOLE, SERIES, CHAPTERS }

/**
 * How the page of a series that was opened from its cover comes in: built whole once it is in its place, and faded in over
 * the bars standing there since the opening's first frame. Only layers change while it fades: nothing is built or drawn
 * twice, which slow devices take long for.
 */
@Stable
internal class Arrival(isIn: Boolean) {
    var isBuilt by mutableStateOf(isIn)
        private set

    /** Whether nothing of the bars is left. */
    var isIn by mutableStateOf(isIn)
        private set

    /** How much of the page is there, 0 to 1. Only read while drawing. */
    var share by mutableFloatStateOf(if (isIn) 1f else 0f)
        private set

    fun build() {
        isBuilt = true
    }

    suspend fun run(isStill: Boolean) {
        if (isIn) return
        snapshotFlow { isBuilt }.first { it }
        if (!isStill) {
            // The one that builds it
            withFrameNanos {}
            var last = withFrameNanos { it }
            while (share < 1f) {
                withFrameNanos { now ->
                    share = (share + ((now - last) / 1e6f).coerceAtMost(SLOW_FRAME_MS) / FADE_MS).coerceAtMost(1f)
                    last = now
                }
            }
        }
        share = 1f
        isIn = true
    }

    private companion object {
        const val FADE_MS = 180f
    }
}

/** On a [column] of the page: its bars, and what they stand for over them. */
@Composable
internal fun Modifier.arrives(
    arrival: Arrival,
    column: ArrivalColumn,
    hasBanner: Boolean,
    isAtEnd: Boolean = false,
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
        val top = when {
            // The banner is over both columns, whose own cuts are steeper
            hasBanner && column == ArrivalColumn.WHOLE -> clock + picture
            hasBanner -> clock + picture + look.pictureCut(PictureEdge.HEADER, size.width.toDp()) / 2
            column == ArrivalColumn.CHAPTERS -> clock
            else -> clock + picture - LIFTED
        }
        val sheet =
            barsOf(column, size.width.toDp(), foot.toDp(), look.margin, names, top, clock + COVER_TOP, hasBanner)
        val x = (look.margin + RAIL).toPx()
        val line = sheet.rows?.let { Offset(if (isAtEnd) size.width - x else x, it.toPx()) }
        onDrawBehind {
            if (arrival.share < 1f) fromStart { with(part) { waits(sheet.bars, line, foot, 1 - arrival.share) } }
        }
    }.graphicsLayer {
        alpha = arrival.share
        // Without a picture of the whole page for it, which weak graphics chips are slow with
        compositingStrategy = CompositingStrategy.ModulateAlpha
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

private val NAMES = listOf(0.62f, 0.48f, 0.7f, 0.54f, 0.4f)
