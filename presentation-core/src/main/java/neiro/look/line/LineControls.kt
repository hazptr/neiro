package neiro.look.line

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.line.CheckSelected
import neiro.look.LookEasing
import neiro.look.LookMark
import neiro.look.LookMotion
import neiro.look.fromStart
import neiro.look.lookColors
import kotlin.math.roundToInt

/** Off a ring at the start of the line, on a bead at its end. */
@Composable
internal fun LineSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier,
    enabled: Boolean,
) {
    val colors = lookColors
    val on by animateFloatAsState(
        if (checked) 1f else 0f,
        tween(LookMotion.TICK_MS, easing = LookEasing),
        label = "switch",
    )
    val touch = if (onCheckedChange == null) {
        Modifier
    } else {
        Modifier
            .minimumInteractiveComponentSize()
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
    }
    Canvas(modifier.then(touch).alpha(if (enabled) 1f else DISABLED).size(48.dp, 32.dp)) {
        fromStart {
            val cy = size.height / 2
            val off = colors.ink.copy(alpha = 0.55f)
            val left = lerp(1.dp.toPx(), 20.dp.toPx(), on)
            val width = lerp(18.dp.toPx(), 28.dp.toPx(), on)
            val height = lerp(18.dp.toPx(), 26.dp.toPx(), on)
            val color = lerp(off, colors.accent, on)
            val thin = LineThin.toPx()
            restLine(left + width - 1.dp.toPx(), size.width, cy, off)
            if (on > 0.02f) {
                // The bead with its line, which is thicker behind it
                val run = 9.dp.toPx()
                val path = beadPath(
                    left = left,
                    right = left + width,
                    cy = cy,
                    height = height,
                    run = run,
                    before = lerp(thin / 2, 1.5.dp.toPx(), on),
                    after = null,
                    overlap = 2.dp.toPx() * on,
                )
                if (left > run) drawRect(color, Offset(0f, cy - 1.5.dp.toPx()), Size(left - run + 1f, 3.dp.toPx()))
                drawPath(path, color, alpha = on)
            }
            if (on < 1f) {
                val ring = 2.dp.toPx()
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left + ring / 2, cy - height / 2 + ring / 2),
                    size = Size(width - ring, height - ring),
                    cornerRadius = CornerRadius(height / 2),
                    style = Stroke(ring),
                    alpha = 1f - on,
                )
            }
        }
    }
}

/** A ring that fills. */
@Composable
internal fun LineMark(mark: LookMark, onClick: (() -> Unit)?, modifier: Modifier, enabled: Boolean) {
    val colors = lookColors
    val on by animateFloatAsState(
        if (mark.isOn) 1f else 0f,
        tween(LookMotion.TICK_MS, easing = LookEasing),
        label = "mark",
    )
    val fill by animateColorAsState(if (mark == LookMark.NOT) colors.ink else colors.accent, label = "markFill")
    val check = rememberVectorPainter(CustomMaterialSymbols.Line.CheckSelected)
    val touch = when {
        onClick == null -> Modifier

        mark.isChoice ->
            Modifier
                .minimumInteractiveComponentSize()
                .selectable(mark.isOn, enabled = enabled, role = Role.RadioButton, onClick = onClick)

        else ->
            Modifier
                .minimumInteractiveComponentSize()
                .toggleable(mark.isOn, enabled = enabled, role = Role.Checkbox) { onClick() }
    }
    Canvas(modifier.then(touch).alpha(if (enabled) 1f else DISABLED).size(24.dp)) {
        val radius = 11.dp.toPx()
        val ring = 2.dp.toPx()
        val rest = colors.ink.copy(alpha = 0.55f)
        drawCircle(lerp(rest, fill, on), radius - ring / 2, style = Stroke(ring))
        if (mark.isChoice) {
            drawCircle(fill, 6.dp.toPx() * on)
            return@Canvas
        }
        drawCircle(fill, radius * on, alpha = on)
        if (!mark.isOn) return@Canvas
        if (mark == LookMark.NOT) {
            val arm = 4.dp.toPx()
            drawLine(colors.bg, center - Offset(arm, arm), center + Offset(arm, arm), ring, StrokeCap.Round)
            drawLine(colors.bg, center + Offset(-arm, arm), center + Offset(arm, -arm), ring, StrokeCap.Round)
        } else {
            val side = 16.dp.toPx() * on
            translate(center.x - side / 2, center.y - side / 2) {
                with(check) { draw(Size(side, side), colorFilter = ColorFilter.tint(colors.onAccent)) }
            }
        }
    }
}

/**
 * The way read with a bead on it for the thumb, [name] in it. Material's slider underneath, so touch, keys and
 * semantics are its own.
 */
@Composable
fun LineSlider(
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    range: IntProgression,
    steps: Int,
    onValueChangeFinished: (() -> Unit)?,
    interactionSource: MutableInteractionSource,
    color: Color = lookColors.accent,
    onColor: Color = lookColors.onAccent,
    thumbWidth: Dp = 28.dp,
    thumbHeight: Dp = 22.dp,
    name: String? = null,
) {
    val rule = lookColors.rule
    val state = key(steps, range) {
        rememberSliderState(
            value = value.toFloat(),
            steps = steps,
            trackRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
    state.value = value.toFloat()
    Slider(
        state = state,
        modifier = modifier.alpha(if (enabled) 1f else DISABLED),
        enabled = enabled,
        onValueChange = { onValueChange(it.roundToInt()) },
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = interactionSource,
        thumb = {
            Box(
                modifier = Modifier
                    .size(thumbWidth, thumbHeight)
                    .drawBehind { sliderBead(color, begun = state.value > range.first) },
                contentAlignment = Alignment.Center,
            ) {
                name?.let { Text(it, color = onColor, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
            }
        },
        track = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(thumbHeight)
                    .drawBehind {
                        // The track starts and ends at the thumb's middle: the line goes on to its outer ends
                        val out = thumbWidth.toPx() / 2
                        val span = range.last - range.first
                        val share = if (span == 0) 0f else (state.value - range.first) / span
                        val at = out + size.width * share
                        val run = SliderRun.toPx()
                        fromStart {
                            translate(left = -out) {
                                val whole = size.width + out * 2
                                if (at - out > run) {
                                    way((at - out - run + 1f) / whole, center.y, color, rule, 4.5.dp, whole)
                                } else {
                                    restLine(0f, whole, center.y, rule)
                                }
                            }
                        }
                    },
            )
        },
    )
}

private fun DrawScope.sliderBead(color: Color, begun: Boolean) = fromStart {
    drawPath(
        beadPath(
            left = 0f,
            right = size.width,
            cy = center.y,
            height = size.height,
            run = SliderRun.toPx(),
            before = if (begun) 2.25.dp.toPx() else LineThin.toPx() / 2,
            after = LineThin.toPx() / 2,
            overlap = 2.dp.toPx(),
        ),
        color,
    )
}

private val SliderRun = 10.dp
private const val DISABLED = 0.38f
