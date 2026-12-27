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
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import neiro.look.LookColors
import neiro.look.LookEasing
import neiro.look.MainButton
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.rememberStill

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
            modifier = if (before == null) Modifier else Modifier.comesWithButton(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            BeadText(text, onColor)
        }
    }
}

/** The mark of the bar that stood there, else a piece of the line until the button has [grown] out of it. */
private fun DrawScope.beadBefore(isWide: Boolean, grown: Float, colors: LookColors): BeadBefore? {
    val share = if (isWide) LineJoint.share() else null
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
    autoSize = TextAutoSize.StepBased(LineType.button.fontSize * 0.7f, LineType.button.fontSize, 0.5.sp),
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
    Box(
        modifier = modifier
            .clickable(remember { MutableInteractionSource() }, null, button.enabled, null, Role.Button, button.onClick)
            .drawBehind {
                fromStart {
                    val run = TrayRun.toPx()
                    val right = size.width - run
                    drawPath(
                        beadPath(0f, right, center.y, size.height, run, null, TrayLine.toPx() / 2, 2.dp.toPx()),
                        Brush.horizontalGradient(
                            0f to button.container,
                            0.3f to button.container,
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
        BeadText(button.together, button.content)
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
            still || LineJoint.share() != null -> grown.snapTo(1f)
            else -> grown.animateTo(1f, tween(240, easing = LookEasing))
        }
    }
    var high by remember { mutableIntStateOf(0) }
    val ground = if (rail != null) {
        Modifier.curvesInto(rail, foot.isAtEnd) { FootTop.toPx() + high / 2f }
    } else {
        Modifier
            .background(colors.bg)
            .meetsEdges(colors.rule) { LineThin.toPx() / 2 }
            .drawBehind {
                // Across the top at rest, so the list ends at something
                fromStart { restLine(0f, size.width, LineThin.toPx() / 2, colors.rule) }
            }
    }
    Box(
        modifier = with(LineJoint) { if (rail == null) ground.isFoot() else ground }
            .then(modifier)
            .fillMaxWidth()
            .padding(top = FootTop, bottom = 6.dp),
    ) {
        val side = FOOT_SIDE + foot.corner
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
                color = button.container,
                onColor = button.content,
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
                before = { beadBefore(rail == null, grown.value, colors) },
            )
        }
        val under = if (button == null && rail == null) Color.Unspecified else colors.bg
        val style = MaterialTheme.typography.labelMedium
        // The library's stays on the thick end of the line
        val (first, last) = if (foot.isStartInside) foot.end to foot.start else foot.start to foot.end
        val start = Modifier.align(Alignment.TopStart).comesWithButton()
        val end = Modifier.align(Alignment.TopEnd).comesWithButton()
        FootAction(foot, false, FOOT_SIDE, colors.accent, style, start, under, side = first)
        FootAction(foot, true, FOOT_SIDE, colors.accent, style, end, under, side = last)
    }
}

private val FootTop = 8.dp

/** Farther than a button or the bar is from the screen's side. */
internal val OFF_SCREEN = 2000.dp
