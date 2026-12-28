package neiro.look.line

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.BarSpots
import neiro.look.LookEasing
import neiro.look.PictureEdge
import neiro.look.Rail
import neiro.look.RailMark
import neiro.look.SideSpots
import neiro.look.TraySpots
import neiro.look.WordSpots
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.onSpot
import neiro.look.rememberTurning
import neiro.selection.LocalTabsPlace
import neiro.story.HEADER_COVER

// The places the one line goes in Line's parts

/**
 * Along the picture's foot, thick up to how much is read, or swelling behind the series' cover; beside the page only its
 * inner corner is round.
 */
@Composable
internal fun linePictureEdge(edge: PictureEdge, share: Float, color: Color, side: Dp): Modifier {
    if (edge == PictureEdge.END) return Modifier.clip(RoundedCornerShape(bottomEnd = 10.dp))
    val rule = lookColors.rule
    if (edge == PictureEdge.HEADER) {
        return Modifier.drawWithContent {
            drawContent()
            fromStart {
                headerLine(color, rule, (side + LineMargin + HEADER_COVER / 2).toPx(), size.height)
            }
        }
    }
    val read by animateFloatAsState(share, tween(LINE_MOVE_MS, easing = LookEasing), label = "read")
    return Modifier.drawWithContent {
        drawContent()
        fromStart { way(read, size.height, color, rule, 6.dp) }
    }
}

/**
 * Across the page at [cy], [peak] high at [centre]; it is out to the sides by the share [out], and thinner until it is.
 */
internal fun DrawScope.headerLine(
    color: Color,
    rule: Color,
    centre: Float,
    cy: Float,
    peak: Float = 7.dp.toPx(),
    out: Float = 1f,
    spread: Float = 68.dp.toPx(),
) {
    val first = centre * (1 - out)
    val last = centre + (size.width - centre) * out
    restLine(first, last, cy, rule)
    val from = centre - spread * 2.5f
    val to = centre + spread * 2.5f
    val high = (0.4f + out).coerceAtMost(1f)
    val swell = Path().apply {
        line(from.coerceAtLeast(first), to.coerceAtMost(last), cy, 3.dp.toPx()) {
            swell(it, centre, LineThin.toPx() / 2, peak, spread) * high
        }
    }
    val along = Brush.horizontalGradient(0f to rule, 0.2f to color, 0.8f to color, 1f to rule, startX = from, endX = to)
    drawPath(swell, along)
}

/** Under the covers, swelling under the marked one. */
@Composable
internal fun lineStripMark(place: Density.() -> Rect): Modifier {
    val colors = lookColors
    return Modifier.meetsEdges(colors.rule) { size.height - 4.dp.toPx() }.drawBehind {
        fromStart {
            val cy = size.height - 4.dp.toPx()
            restLine(0f, size.width, cy, colors.rule)
            val at = place()
            val centre = at.center.x
            val from = centre - at.width
            val to = centre + at.width
            val swell = Path().apply {
                line(from.coerceAtLeast(0f), to.coerceAtMost(size.width), cy, 3.dp.toPx()) {
                    swell(it, centre, LineThin.toPx() / 2, 4.dp.toPx(), 26.dp.toPx())
                }
            }
            val (rule, ink) = colors.rule to colors.ink
            drawPath(
                swell,
                Brush.horizontalGradient(0f to rule, 0.2f to ink, 0.8f to ink, 1f to rule, startX = from, endX = to),
            )
        }
    }
}

/**
 * The tray's upper edge: swollen under the cover, and on past it round the corner and down into the button, thick all
 * the way there; without one it goes back along the foot where the tray [isRound][TraySpots.isRound], else it runs out to
 * both sides. As the tray opens it is drawn, from the cover on.
 */
@Composable
internal fun lineTrayEdge(spots: Density.() -> TraySpots): Modifier {
    val colors = lookColors
    return Modifier.drawBehind {
        drawRect(colors.bg)
        fromStart {
            val at = spots()
            val half = TrayLine.toPx() / 2
            val round = 22.dp.toPx()
            val side = size.width - TraySide.toPx()
            val isTurned = at.button != null || at.isRound
            val turn = if (isTurned) side - round else size.width
            // How far it is drawn on this side of the cover, and on the other all the way round
            val back = at.cover * (1 - (at.share * 2.2f).coerceAtMost(1f))
            val foot = size.height - half
            val all = (if (at.isRound) foot + size.width else at.button ?: 0f) + size.width - at.cover
            val way = all * at.share
            val swells = (at.share * 4).coerceAtMost(1f)
            val swell = Path().apply {
                line(back, minOf(turn, at.cover + way), 0f, 3.dp.toPx()) { x ->
                    // At rest where the screen ends, thick where it goes on
                    val from = LineThin.toPx() / 2
                    val plain = if (x < at.cover || isTurned) {
                        from + (half - from) * (x / at.cover).coerceAtMost(1f)
                    } else {
                        from
                    }
                    maxOf(plain, swell(x, at.cover, plain, 6.dp.toPx(), 34.dp.toPx()) * swells)
                }
            }
            drawPath(swell, colors.ink)
            val left = at.cover + way - turn
            if (!isTurned || left <= 0f) return@fromStart
            val down = Path().apply {
                moveTo(turn - 1f, 0f)
                quadraticTo(side, 0f, side, round)
                val end = at.button ?: foot
                lineTo(side, end - round)
                // Level where it meets the button's end, at the page's margin
                quadraticTo(
                    side,
                    end,
                    if (at.button ==
                        null
                    ) {
                        side - round
                    } else {
                        size.width - LineMargin.toPx() - 1f
                    },
                    end,
                )
                if (at.button == null) lineTo(0f, end)
            }
            val drawn = if (at.share >= 1f) {
                down
            } else {
                Path().also { PathMeasure().apply { setPath(down, false) }.getSegment(0f, left, it) }
            }
            drawPath(drawn, colors.ink, style = Stroke(half * 2))
        }
    }
}

/** How thick the line is on its way round the tray. */
internal val TrayLine = 3.dp

/** How far from the screen's side it goes down. */
private val TraySide = 8.dp

/** Under the words, swelling under the one shown; [minor] ones have only a stroke of it. */
@Composable
internal fun lineWordTrack(minor: Boolean, spots: Density.() -> WordSpots): Modifier {
    val colors = lookColors
    val joined = if (minor) Modifier else Modifier.meetsEdges(colors.rule) { size.height - WordLine.toPx() }
    return joined.drawBehind {
        fromStart {
            val at = spots()
            val beside = (WordGap / 2).toPx()
            if (!at.isShown) {
                if (!minor) restLine(0f, size.width, size.height - WordLine.toPx(), colors.rule)
                return@fromStart
            }
            if (minor) {
                val y = size.height - 9.dp.toPx()
                val from = Offset(at.from + beside, y)
                drawLine(colors.ink, from, Offset(at.to - beside, y), 2.dp.toPx(), StrokeCap.Round)
                return@fromStart
            }
            wordLine(at.from + beside, at.to - beside, colors)
        }
    }
}

/**
 * Down a list: thick where chapters are read, meeting its neighbours halfway, swollen at the one to go on with, broken
 * where some are missing, round where it ends.
 */
@Composable
internal fun lineRail(rail: Rail, x: Dp): Modifier {
    val colors = lookColors
    val read = rail.color.takeOrElse { colors.mid }
    // Gets as thick as it is to be where some is read now
    val done = rememberTurning(DoneShares(rail), lookMotion.slide(), DoneShares::to)
    return Modifier.drawWithCache {
        val shares = done()
        val cross = x.toPx()
        val middle = size.height / 2
        val from = if (rail.above) 0f else middle
        val to = if (rail.below) size.height else middle
        val thin = LineThin.toPx() / 2
        val thick = 2.5.dp.toPx()
        fun half(done: Float) = lerp(thin, thick, done)
        val own = half(shares.here)
        val bend = 14.dp.toPx()
        val isHere = rail.mark == RailMark.HERE
        val isPicked = rail.mark == RailMark.PICKED
        val aside = cross + 24.dp.toPx()
        val branch = if (isPicked || rail.mark == RailMark.BRANCH) {
            // As wide as the line where it leaves it
            val half = if (isPicked) 1.5.dp.toPx() else thin
            val turn = cross + (aside - cross) * 0.3f
            Path().apply {
                moveTo(cross - own, 0f)
                cubicTo(cross - own, middle + half, turn, middle + half, aside, middle + half)
                lineTo(aside, middle - half)
                cubicTo(turn, middle - half, cross + own, middle - half, cross + own, 0f)
                close()
            }
        } else {
            null
        }
        val path = Path()
        val isColoured = isHere || shares.most > 0f
        if (isColoured) {
            path.line(from, to, cross, 1.5.dp.toPx(), vertical = true) { y ->
                val plain = when {
                    rail.above && y < bend -> meet(half(shares.above), own, y / bend)
                    rail.below && y > size.height - bend ->
                        meet(half(shares.below), own, (size.height - y) / bend)
                    else -> own
                }
                if (isHere) maxOf(plain, swell(y, middle, 0f, 8.dp.toPx(), 11.dp.toPx())) else plain
            }
        }
        onDrawBehind {
            fromStart(isTurned = rail.isAtEnd) {
                if (rail.mark == RailMark.GAP) {
                    val gap = 8.dp.toPx()
                    restLine(from, middle - gap, cross, colors.rule, vertical = true)
                    restLine(middle + gap, to, cross, colors.rule, vertical = true)
                    return@fromStart
                }
                val shown = if (isHere) read else lerp(colors.rule, read, shares.most)
                if (branch != null) {
                    // From under the line to the upload, which is a bead when it is the one listed. The line ends in the
                    // last one
                    val color = if (isPicked) colors.ink else colors.rule
                    drawPath(branch, if (rail.below) color else shown)
                    drawCircle(color, (if (isPicked) 6.dp else 2.5.dp).toPx(), Offset(aside, middle))
                    if (!rail.below) return@fromStart
                }
                if (isColoured) drawPath(path, shown) else restLine(from, to, cross, shown, vertical = true)
                if (branch != null) return@fromStart
                val end = maxOf(own, 2.5.dp.toPx())
                if (!rail.above && shares.here > 0f) drawCircle(shown, end, Offset(cross, from))
                if (!rail.below) drawCircle(shown, end, Offset(cross, to))
            }
        }
    }
}

/** How much of a row's line, and of its neighbours', is as thick as what is read. */
private data class DoneShares(val above: Float, val here: Float, val below: Float) {
    constructor(rail: Rail) : this(share(rail.doneAbove), share(rail.done), share(rail.doneBelow))

    val most: Float get() = maxOf(above, here, below)

    fun to(other: DoneShares, part: Float) =
        DoneShares(lerp(above, other.above, part), lerp(here, other.here, part), lerp(below, other.below, part))

    private companion object {
        fun share(isDone: Boolean) = if (isDone) 1f else 0f
    }
}

/** Between two thicknesses, eased, [part] of the way from halfway between them to [own]. */
private fun meet(other: Float, own: Float, part: Float): Float {
    val eased = part * part * (3 - 2 * part)
    val half = (other + own) / 2
    return half + (own - half) * eased
}

/** From the bar's bead to the sides of its tab. */
internal val BeadOut = 10.dp

/** How much higher the bar's bead is than an icon. */
internal val BeadOver = 22.dp

/** Along the bar from tab to tab, up to each icon and on after it, and open into a bead at the one shown. */
@Composable
internal fun lineBarTrack(spots: () -> BarSpots, sunk: () -> Float): Modifier {
    val colors = lookColors
    // Drawn once, not again for every frame that scrolls behind it
    val sides = Modifier.drawBehind {
        restLine(-OFF_SCREEN.toPx(), 0f, center.y, colors.rule)
        restLine(size.width, size.width + OFF_SCREEN.toPx(), center.y, colors.rule)
    }
    val density = LocalDensity.current
    val mark = with(LineJoint) {
        Modifier.isBar { with(density) { spots().let { it.from + BeadOut.toPx()..it.to - BeadOut.toPx() } } }
    }
    return sides.then(mark).meetsEdges(colors.rule, reaches = true) {
        center.y
    }.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawBehind {
        fromStart {
            val at = spots()
            var drawn = 0f
            repeat(at.count) { index ->
                val content = at.content(index)
                val beside = 5.dp.toPx()
                restLine(drawn, content - beside, center.y, colors.rule)
                drawn = content + at.icon + at.name(index) + beside
            }
            restLine(drawn, size.width, center.y, colors.rule)
            // It sinks along the line, which it is as thick as in the end
            val down = sunk()
            if (down == 1f) return@fromStart
            val out = BeadOut.toPx() - BEAD_SPREADS.toPx() * down
            val height = lerp(at.icon + BeadOver.toPx() + 6.dp.toPx() * at.held, LineThin.toPx(), down)
            val run = 12.dp.toPx() + BEAD_RUNS.toPx() * down
            val thin = LineThin.toPx() / 2
            drawPath(
                beadPath(at.from + out, at.to - out, center.y, height, run, thin, thin, overlap = 2.dp.toPx()),
                lerp(colors.ink, colors.rule, down),
            )
        }
    }
}

/** The line the actions for what is picked stand on, open round each of [count] icons. */
@Composable
internal fun lineActionTrack(count: Int, side: Dp): Modifier {
    val rule = lookColors.rule
    return Modifier.drawBehind {
        val gap = ACTION_GAP.toPx() / 2
        val inside = side.toPx()
        val step = (size.width - inside * 2) / count
        var from = -OFF_SCREEN.toPx()
        for (index in 0 until count) {
            val at = inside + step * (index + 0.5f)
            restLine(from, at - gap, center.y, rule)
            from = at + gap
        }
        restLine(from, size.width + OFF_SCREEN.toPx(), center.y, rule)
    }
}

/** They come once what stood there has gone, on the page's ground; a page's foot has its edge over them. */
@Composable
internal fun lineActionsCome(isUnder: () -> Boolean, part: () -> Float): Modifier {
    val colors = lookColors
    val isFoot = LocalTabsPlace.current == null
    return Modifier.drawBehind {
        val seen = if (isUnder()) 1f else lineAfter(part())
        drawRect(colors.bg, alpha = seen)
        if (isFoot) drawRect(colors.rule, size = Size(size.width, LineThin.toPx()), alpha = seen)
    }.graphicsLayer { alpha = lineAfter(part()) }
}

/** How much is seen of what goes from the line, in the first half of the way, and of what comes on it in the other. */
internal fun lineAfter(part: Float): Float = (part * 2 - 1).coerceIn(0f, 1f)

/** Of what stood there, but for the bead's last bit, over which that comes. */
internal fun lineBefore(part: Float): Float = (2 - part * 2).coerceIn(0f, 1f)

/** Of the things on it, which are gone when the first of the others comes. */
internal fun lineThings(part: Float): Float = (1 - part * 2).coerceIn(0f, 1f)

private val ACTION_GAP = 44.dp

/** What a bead gets longer by at each side as it sinks into the line, and its shoulders. */
internal val BEAD_SPREADS = 30.dp
internal val BEAD_RUNS = 40.dp

/** The bar's edge is the line, swollen beside the row shown; half of that lies over the page. */
@Composable
internal fun lineSideTrack(spots: Density.() -> SideSpots): Modifier {
    val colors = lookColors
    return Modifier.drawBehind {
        drawRect(colors.bg)
        fromStart {
            restLine(0f, size.height, size.width, colors.rule, vertical = true)
            val peak = 7.dp.toPx()
            val spread = 16.dp.toPx()
            onSpot(spots(), over = peak) { at ->
                val swell = Path().apply {
                    line(at.middle - spread * 3, at.middle + spread * 3, size.width, 2.dp.toPx(), vertical = true) {
                        swell(it, at.middle, LineThin.toPx() / 2, peak, spread)
                    }
                }
                drawPath(swell, colors.ink)
            }
        }
    }
}

/** How far a series is read, as the line along its cover's foot, on a thin one of the page. */
@Composable
internal fun lineCoverProgress(share: Float): Modifier {
    if (share <= 0f) return Modifier
    val colors = lookColors
    val rest = lerp(colors.bg, colors.ink, 0.28f)
    return Modifier.drawWithContent {
        drawContent()
        val high = CoverLine.toPx()
        val top = size.height - high
        drawRect(colors.bg, Offset(0f, top - LineThin.toPx()), Size(size.width, high + LineThin.toPx()))
        drawRect(rest, Offset(0f, top), Size(size.width, high))
        // Seen from the first chapter on, past the cover's round corner, and still open before the last
        val end = if (share >= 1f) size.width + high else (size.width * share).coerceIn(high * 2, size.width - high)
        fromStart { drawRoundRect(colors.ink, Offset(-high, top), Size(end + high, high), CornerRadius(high / 2)) }
    }
}

/** How high the line on a cover is. */
internal val CoverLine = 6.dp

/** A cover there is no picture for: the line across its foot, swollen in the middle. */
@Composable
internal fun lineBlank(): Modifier {
    val rule = lookColors.rule
    return Modifier.drawWithCache {
        val swell = Path().apply {
            line(0f, size.width, size.height * 0.68f, 2.dp.toPx()) {
                swell(it, size.width / 2, LineThin.toPx() / 2, 4.dp.toPx(), size.width / 5)
            }
        }
        onDrawBehind { drawPath(swell, rule) }
    }
}
