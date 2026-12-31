package neiro.look.line

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import neiro.look.LookEasing
import neiro.look.LookField
import neiro.look.LookLabel
import neiro.look.OverField
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.lookMotion

// What the app puts in boxes, without them

/** The line under a chosen word that has none of its own to stand on. */
fun DrawScope.wordLine(color: Color) {
    val y = size.height + 5.dp.toPx()
    drawPath(
        Path().apply {
            line(0f, size.width, y, 2.dp.toPx()) {
                swell(it, size.width / 2, 0f, 1.5.dp.toPx(), size.width * 0.38f)
            }
        },
        color,
    )
}

/** A choice as a word; on, it has the accent and the line under it. */
@Composable
internal fun LineChoice(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    icon: (@Composable () -> Unit)?,
) {
    val colors = lookColors
    val color = when {
        !enabled -> colors.mid.copy(alpha = 0.5f)
        selected -> colors.accent
        else -> colors.mid
    }
    // The app sets it to none where its chips stand close together
    val touch = LocalMinimumInteractiveComponentSize.current
    val high = if (touch.isSpecified && touch < 32.dp) 32.dp else 48.dp
    Row(
        modifier = modifier
            // The word starts where a heading over it does
            .offset(x = (-4).dp)
            .selectable(selected, enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .heightIn(min = high)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides color) {
            icon?.invoke()
            val weight = if (selected) FontWeight(650) else FontWeight.Medium
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = weight)) {
                Box(Modifier.drawBehind { if (selected) wordLine(color) }) { label() }
            }
        }
    }
}

/** An item of a list, on the page itself; it takes in most of the room the app leaves beside its boxes. */
@Composable
internal fun LineCardItem(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .outset(12.dp)
            .background(lookColors.bg),
        content = content,
    )
}

/** Wider than its place by [out] on both sides. */
internal fun Modifier.outset(out: Dp) = layout { measurable, constraints ->
    val wide = constraints.maxWidth + out.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-out.roundToPx(), 0) }
}

@Composable
internal fun LineCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
internal fun LineSection(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) {
        Text(
            text = title,
            modifier = Modifier
                .padding(start = LineMargin, end = LineMargin, top = 20.dp, bottom = 8.dp)
                .semantics { heading() },
            color = lookColors.ink,
            style = LineType.group,
        )
    }
    Column(Modifier.fillMaxWidth().padding(start = LineMargin, end = LineMargin, bottom = 8.dp), content = content)
}

@Composable
internal fun LineTag(text: String, color: Color, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = 2.dp, vertical = 2.dp),
        color = color,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A bead at the end of the line, which goes on to the edge of the screen, 16 away. */
@Composable
internal fun LineFloatingButton(
    text: @Composable () -> Unit,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    expanded: Boolean,
) {
    val colors = lookColors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) 1f else 0f, tween(160, easing = LookEasing), label = "press")
    Row(
        modifier = modifier
            .drawBehind {
                fromStart {
                    val run = 22.dp.toPx()
                    val body = size.width - 10.dp.toPx()
                    val end = body + run
                    val thin = LineThin.toPx() / 2
                    val high = size.height - 4.dp.toPx() * squeeze
                    drawPath(
                        beadPath(0f, body, center.y, high, run, null, thin, 2.dp.toPx()),
                        Brush.horizontalGradient(
                            0f to colors.accent,
                            1f - 0.3f * run / end to colors.accent,
                            1f to colors.rule,
                            startX = 0f,
                            endX = end,
                        ),
                    )
                    restLine(end - 1f, size.width + 16.dp.toPx(), center.y, colors.rule)
                }
            }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .widthIn(min = 72.dp)
            .padding(start = 18.dp, end = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onAccent) {
            icon()
            if (expanded) ProvideTextStyle(MaterialTheme.typography.titleMedium) { text() }
        }
    }
}

/** A field on the line, which swells under its words while it's typed in. */
@Composable
internal fun lineField(focused: Boolean): LookField {
    val colors = lookColors
    val lift by animateFloatAsState(if (focused) 1f else 0f, lookMotion.slide(), label = "field")
    return LookField(
        container = Color.Transparent,
        shape = RectangleShape,
        margin = FIELD_MARGIN,
        modifier = Modifier.meetsEdges(colors.rule, reaches = true) { size.height }.drawBehind {
            fromStart {
                val out = FIELD_MARGIN.toPx()
                val y = size.height
                restLine(-out, size.width + out, y, colors.rule)
                if (lift == 0f) return@fromStart
                drawPath(
                    Path().apply {
                        line(0f, size.width, y, 3.dp.toPx()) {
                            swell(it, 110.dp.toPx(), 0f, 2.5.dp.toPx() * lift, 60.dp.toPx())
                        }
                    },
                    colors.accent,
                )
            }
        },
    )
}

/** What stands on a line, which swells at its start while it is typed in. */
@Composable
internal fun LineLabelled(label: LookLabel, modifier: Modifier, content: @Composable () -> Unit) {
    val rule = lookColors.rule
    val lift by animateFloatAsState(if (label.isLive) 1f else 0f, lookMotion.slide(), label = "field")
    OverField({ label.Draw(MaterialTheme.typography.bodyMedium) }, modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    fromStart {
                        val y = size.height - LineThin.toPx() / 2
                        restLine(0f, size.width, y, rule)
                        if (lift == 0f) return@fromStart
                        val long = minOf(220.dp.toPx(), size.width)
                        val swelling = Path().apply {
                            line(0f, long, y, 3.dp.toPx()) {
                                swell(it, long / 2, 0f, 2.75.dp.toPx() * lift, long * 0.27f)
                            }
                        }
                        drawPath(swelling, label.color)
                    }
                }
                .heightIn(min = 48.dp)
                .padding(top = 8.dp, bottom = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            content()
        }
    }
}

private val FIELD_MARGIN = 8.dp
