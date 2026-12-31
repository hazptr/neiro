package neiro.look.line

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import neiro.look.FOOT_SIDE
import neiro.look.Foot
import neiro.look.FootAction
import neiro.look.FootText
import neiro.look.Hold
import neiro.look.LargestFirst
import neiro.look.LookColors
import neiro.look.LookEasing
import neiro.look.LookMotion.Companion.RING_MS
import neiro.look.MainButton
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.rememberSince
import neiro.look.rememberStill
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * The main button: the line comes in thick from the start edge, opens into it, and goes on thin to the other. [inRow] it
 * is lower and only a swell of the line behind it, [isTurned] the line comes from the end.
 */
@Composable
internal fun LineButton(
    text: String,
    color: Color,
    onColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    side: Dp = 46.dp,
    startSide: Dp = side,
    run: Dp = 30.dp,
    enabled: Boolean = true,
    hold: Hold? = null,
    inRow: Boolean = false,
    isTurned: Boolean = false,
    before: (DrawScope.() -> BeadBefore?)? = null,
    inside: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    val rule = lookColors.rule
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) 1f else 0f, tween(160, easing = LookEasing), label = "press")
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (inRow) Modifier else Modifier.meetsEdges(rule) { center.y })
            .drawBehind {
                fromStart(isTurned) {
                    val was = before?.invoke(this)
                    val part = was?.part ?: 1f
                    fun since(old: Float?, now: Float) = if (old == null) now else lerp(old, now, part)
                    lineBead(
                        left = since(was?.left, startSide.toPx()),
                        right = since(was?.right, size.width - side.toPx()),
                        height = since(was?.high, size.height - 4.dp.toPx() * squeeze),
                        run = since(was?.run, run.toPx()),
                        color = if (was == null) color else lerp(was.color, color, (part * 1.6f).coerceAtMost(1f)),
                        before = if (inRow) LineThin else lerp(LineThin, 4.4.dp, part),
                        beforeColor = if (inRow) rule else lerp(rule, color, part),
                        afterColor = rule,
                    )
                }
            }
            .then(if (inRow) Modifier else Modifier.padding(start = startSide, end = side))
            .combinedClickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onLongClickLabel = hold?.label,
                onLongClick = hold?.run,
                onClick = onClick,
            )
            .heightIn(min = if (inRow) 48.dp else 58.dp)
            .padding(horizontal = if (inRow) 12.dp else run / 2, vertical = if (inRow) 12.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = inside,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            BeadText(text, onColor)
        }
    }
}

/** How far off its place the line is [spent] ms after it was plucked, in dp: up first, then to and fro, less and less. */
internal fun plucked(spent: Float): Float =
    if (spent < RING_MS) -11 * sin(spent * 0.045f) * exp(-spent / 120) * (1 - spent / RING_MS) else 0f

/** The piece of the line at the top that was plucked at [centre], over the one at rest, on the page's ground. */
private fun DrawScope.pluckedLine(bend: Float, centre: Float, colors: LookColors) {
    val spread = 26.dp.toPx()
    val from = (centre - spread * 2.5f).coerceAtLeast(0f)
    val to = centre + spread * 2.5f
    val cy = LineThin.toPx() / 2
    val off = { x: Float -> bend.dp.toPx() * exp(-((x - centre) / spread).pow(2)) }
    drawRect(colors.bg, Offset(from, 0f), Size(to - from, LineThin.toPx()))
    // As much thicker there
    val more = minOf(1.5f, abs(bend) / 4).dp.toPx() / 2
    val line = Path().apply {
        line(from, to, cy, 2.dp.toPx(), bend = off) { cy + more * exp(-((it - centre) / spread).pow(2)) }
    }
    drawPath(line, if (abs(bend) > 0.4f) colors.accent else colors.rule)
}

/** The line again, into which the button from [side] on sinks [picking] of the way; null before. */
private fun DrawScope.sinking(picking: Float, side: Dp, colors: LookColors): BeadBefore? {
    if (picking == 0f) return null
    val left = side.toPx() - BEAD_SPREADS.toPx()
    val run = 20.dp.toPx() + BEAD_RUNS.toPx()
    return BeadBefore(1 - picking, left, size.width - left, LineThin.toPx(), run, colors.rule)
}

/** The mark of the bar that stood there, [share] of the way, else a piece of the line until the button has [grown] out of it. */
private fun DrawScope.beadBefore(share: Float?, grown: Float, colors: LookColors): BeadBefore? {
    val mark = LineJoint.mark()
    return when {
        share != null && mark != null ->
            BeadBefore(share, mark.start, mark.endInclusive, 46.dp.toPx(), 14.dp.toPx(), colors.ink)

        grown == 1f -> null

        else -> {
            val half = 24.dp.toPx()
            BeadBefore(grown, center.x - half, center.x + half, LineThin.toPx(), 20.dp.toPx(), colors.rule)
        }
    }
}

@Composable
private fun BeadText(text: String, color: Color) = Text(
    text = text,
    color = color,
    style = LineType.button,
    autoSize = LargestFirst(LineType.button.fontSize * 0.7f, LineType.button.fontSize, 0.5.sp),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** What the button's bead comes out of, [part] of the way to it: where that is from the start, and its color. */
internal class BeadBefore(
    val part: Float,
    val left: Float,
    val right: Float,
    val high: Float,
    val run: Float,
    val color: Color,
)

/** The bead the tray's line ends in: round at its start, the line at its end. */
@Composable
internal fun LineTrayButton(button: MainButton, modifier: Modifier) {
    val ink = lookColors.ink
    val ground = button.ground
    Box(
        modifier = modifier
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = button.enabled,
                role = Role.Button,
                onLongClickLabel = button.hold?.label,
                onLongClick = button.hold?.run,
                onClick = button.onClick,
            )
            .drawBehind {
                fromStart {
                    val run = TrayRun.toPx()
                    val right = size.width - run
                    drawPath(
                        beadPath(0f, right, center.y, size.height, run, null, TrayLine.toPx() / 2, 2.dp.toPx()),
                        Brush.horizontalGradient(
                            0f to ground,
                            0.3f to ground,
                            1f to ink,
                            startX = right,
                            endX = size.width,
                        ),
                    )
                }
            }
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .padding(start = 18.dp, end = 18.dp + TrayRun, top = 14.dp, bottom = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BeadText(button.together, button.ink)
    }
}

private val TrayRun = 20.dp

/**
 * The line across the whole width through a bead from [left] to [right], turning from [beforeColor] to the bead's
 * [color] and on to [afterColor]; it starts at rest and is [before] thick where it reaches the bead.
 */
internal fun DrawScope.lineBead(
    left: Float,
    right: Float,
    height: Float,
    run: Float,
    color: Color,
    before: Dp,
    beforeColor: Color,
    afterColor: Color,
    cy: Float = center.y,
) {
    val thin = LineThin.toPx()
    val start = left - run
    val end = right + run
    if (end < size.width) restLine(end - 1f, size.width, cy, afterColor)
    val span = end - start
    drawPath(
        beadPath(left, right, cy, height, run, before.toPx() / 2, thin / 2, 2.dp.toPx()),
        Brush.horizontalGradient(
            0f to beforeColor,
            run * 0.3f / span to color,
            // Where it's down to the line again, not on its shoulder
            1f - run * 0.3f / span to color,
            1f to afterColor,
            startX = start,
            endX = end,
        ),
    )
    // Over the bead's edge, so that no seam shows
    if (start > 0f) {
        drawPath(
            Path().apply {
                line(0f, start + 2f, cy, 3.dp.toPx()) { x -> (thin + (before.toPx() - thin) * (x / start)) / 2 }
            },
            beforeColor,
        )
    }
}

/** [LineButton] from edge to edge, with an action at either side on its line, which comes from the chapters beside it. */
@Composable
internal fun LineFoot(foot: Foot, modifier: Modifier) {
    val colors = lookColors
    val button = foot.button
    val run = 20.dp
    val rail = foot.rail
    // Chapters that come in late: the button grows out of the line they make it a part of
    val still = rememberStill()
    val grown = remember { Animatable(if (button == null) 0f else 1f) }
    LaunchedEffect(button != null) {
        when {
            button == null -> grown.snapTo(0f)
            still || foot.joined() != null -> grown.snapTo(1f)
            else -> grown.animateTo(1f, tween(240, easing = LookEasing))
        }
    }
    var high by remember { mutableIntStateOf(0) }
    val since = rememberSince(foot.start.active, RING_MS)
    val ground = if (rail != null) {
        Modifier.curvesInto(rail, foot.railStart, foot.isAtEnd) { FootTop.toPx() + high / 2f }
    } else {
        Modifier
            .background(colors.bg)
            .meetsEdges(colors.rule) { LineThin.toPx() / 2 }
            .drawBehind {
                // Across the top at rest, so the list ends at something
                fromStart {
                    restLine(0f, size.width, LineThin.toPx() / 2, colors.rule)
                    val bend = if (foot.start.active) plucked(since()) else 0f
                    if (bend != 0f) pluckedLine(bend, (foot.startCorner + FOOT_SIDE / 2).toPx(), colors)
                }
            }
    }
    Box(
        modifier = with(LineJoint) { if (rail == null) ground.isFoot() else ground }
            .then(modifier)
            .fillMaxWidth()
            .padding(top = FootTop, bottom = FootUnder),
    ) {
        val side = FOOT_SIDE + foot.corner
        val things = Modifier.graphicsLayer { alpha = lineThings(foot.picking()) }
        if (button == null && rail != null) {
            Box(
                modifier = Modifier
                    .onSizeChanged { high = it.height }
                    .fillMaxWidth()
                    .heightIn(min = 58.dp)
                    .padding(horizontal = side),
                contentAlignment = Alignment.Center,
            ) {
                if (foot.text.isNotEmpty()) FootText(foot.text, Modifier.background(colors.bg))
            }
        } else if (button == null) {
            // Only the line until it is known what there is to read
            if (foot.text.isEmpty()) {
                Spacer(
                    Modifier.fillMaxWidth().height(58.dp).drawBehind {
                        restLine(0f, size.width, center.y, colors.rule)
                    },
                )
            } else {
                FootText(foot.text, Modifier.align(Alignment.Center).padding(horizontal = side))
            }
        } else {
            LineButton(
                text = button.together,
                color = button.ground,
                onColor = button.ink,
                onClick = button.onClick,
                // On a tablet the button is narrower than the screen, the line isn't
                modifier = Modifier.onSizeChanged { high = it.height }.drawBehind {
                    if (rail != null) return@drawBehind
                    restLine(-OFF_SCREEN.toPx(), 0f, center.y, colors.rule)
                    restLine(size.width, size.width + OFF_SCREEN.toPx(), center.y, colors.rule)
                },
                side = side + run,
                run = run,
                enabled = button.enabled,
                hold = button.hold,
                isTurned = foot.isStartInside,
                before = {
                    sinking(foot.picking(), side + run, colors)
                        ?: beadBefore(foot.takeIf { rail == null }?.joined(), grown.value, colors)
                },
                inside = things.comesWithButton(foot),
            )
        }
        val under = if (button == null && rail == null) Color.Unspecified else colors.bg
        val style = MaterialTheme.typography.labelMedium
        // The library's stays on the thick end of the line
        val (first, last) = if (foot.isStartInside) foot.end to foot.start else foot.start to foot.end
        val start = Modifier.align(Alignment.TopStart).then(things).comesWithButton(foot)
        val end = Modifier.align(Alignment.TopEnd).then(things).comesWithButton(foot)
        FootAction(foot, false, FOOT_SIDE, colors.accent, style, start, under, side = first)
        FootAction(foot, true, FOOT_SIDE, colors.accent, style, end, under, side = last)
    }
}

internal val FootTop = 8.dp
internal val FootUnder = 6.dp

/** Farther than a button or the bar is from the screen's side. */
internal val OFF_SCREEN = 2000.dp
