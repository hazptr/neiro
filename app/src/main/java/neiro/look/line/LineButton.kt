package neiro.look.line

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import neiro.look.FOOT_SIDE
import neiro.look.Foot
import neiro.look.FootAction
import neiro.look.FootText
import neiro.look.MainButton
import neiro.look.lookColors

/** The main button: the line comes in thick from the start edge, opens into it, and goes on thin to the other. */
@Composable
internal fun LineButton(
    text: String,
    color: Color,
    onColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    side: Dp = 46.dp,
    run: Dp = 30.dp,
    enabled: Boolean = true,
) {
    val rule = lookColors.rule
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) 1f else 0f, tween(160, easing = LineMove), label = "press")
    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                fromStart {
                    lineBead(
                        left = side.toPx(),
                        right = size.width - side.toPx(),
                        height = size.height - 4.dp.toPx() * squeeze,
                        run = run.toPx(),
                        color = color,
                        before = 4.4.dp,
                        beforeColor = color,
                        afterColor = rule,
                    )
                }
            }
            .padding(horizontal = side)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(horizontal = minOf(24.dp, side / 2), vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        BeadText(text, onColor)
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
    if (start > 0f) {
        drawPath(
            Path().apply {
                line(0f, start + 1f, cy, 3.dp.toPx()) { x -> (thin + (before.toPx() - thin) * (x / start)) / 2 }
            },
            beforeColor,
        )
    }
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
}

/** The bead of [LineButton] with an action at either side, where the line comes from and goes to. */
@Composable
internal fun LineFoot(foot: Foot, modifier: Modifier) {
    val colors = lookColors
    val button = foot.button
    val run = 20.dp
    Row(
        modifier = Modifier
            .background(colors.bg)
            .drawBehind {
                // Across the top at rest, so the list ends at something
                fromStart { restLine(0f, size.width, LineThin.toPx() / 2, colors.rule) }
            }
            .then(modifier)
            .padding(top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FootAction(foot.start, FOOT_SIDE, colors.accent, MaterialTheme.typography.labelMedium)
        if (button == null) {
            FootText(foot.text, Modifier.weight(1f))
        } else {
            LineButton(
                text = button.together,
                color = button.container,
                onColor = button.content,
                onClick = button.onClick,
                modifier = Modifier.weight(1f),
                side = run,
                run = run,
                enabled = button.enabled,
            )
        }
        FootAction(foot.end, FOOT_SIDE, colors.accent, MaterialTheme.typography.labelMedium)
    }
}
