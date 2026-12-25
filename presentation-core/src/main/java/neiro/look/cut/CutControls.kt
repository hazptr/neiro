package neiro.look.cut

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import neiro.look.LookColors
import neiro.look.LookMark
import neiro.look.LookTab
import neiro.look.lookColors
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA

/** A tab or category in a strip without gaps, cut out in ink when [selected]; [first], [last]: at the strip's ends. */
@Composable
fun CutTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    first: Boolean = false,
    last: Boolean = false,
    height: Dp = TabHeight,
    /** Takes the width it is given. */
    fills: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    role: Role = Role.Tab,
    marks: @Composable RowScope.() -> Unit = {},
) {
    val colors = lookColors
    val on = animateFloatAsState(if (selected) 1f else 0f, cutSpec(), label = "tab")
    val content by animateColorAsState(if (selected) colors.bg else colors.ink, cutSpec(), label = "tabText")
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            // Its gutters lie on its neighbours
            .zIndex(if (selected) 1f else 0f)
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected }
            .combinedClickable(
                interactionSource = interactions,
                indication = null,
                role = role,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = (if (fills) Modifier.fillMaxWidth() else Modifier)
                .background(colors.tone)
                .pickedPanel(on, colors, first, last)
                .indication(interactions, ripple())
                .heightIn(min = height)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides content) {
                Text(
                    text = text,
                    modifier = Modifier.weight(1f, fill = false),
                    color = content,
                    style = CutType.rowSmall.fitted(text),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (count != null) {
                    Text(
                        text = count.toString(),
                        modifier = Modifier.padding(start = 6.dp),
                        color = content.copy(alpha = 0.72f),
                        style = CutType.small,
                        maxLines = 1,
                    )
                }
                marks()
            }
        }
    }
}

/** [tabs] in one strip that takes the width it is given. */
@Composable
internal fun CutStrip(
    tabs: List<LookTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    role: Role = Role.Tab,
) {
    Row(modifier.fillMaxWidth().selectableGroup()) {
        tabs.forEachIndexed { index, tab ->
            CutTab(
                text = tab.text,
                selected = index == selected,
                onClick = { onSelect(index) },
                // As wide as its name asks for, so a long one isn't cut beside a short one
                modifier = Modifier.weight(tab.text.length.coerceIn(7, 16).toFloat()),
                count = tab.count,
                first = index == 0,
                last = index == tabs.lastIndex,
                fills = true,
                role = role,
            )
        }
    }
}

/** A choice, a filter or something small to do: a straight panel, in the accent while [selected]. */
@Composable
fun CutChoice(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = lookColors
    val fill by animateColorAsState(if (selected) colors.accent else colors.tone, cutSpec(), label = "chip")
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .semantics { this.selected = selected }
            .combinedClickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = role,
                onClickLabel = onClickLabel,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .alpha(if (enabled) 1f else DISABLED_ALPHA)
                .clip(CoverCorners)
                .indication(interactions, ripple())
                .drawBehind { drawRect(fill) }
                .heightIn(min = 34.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            CompositionLocalProvider(
                LocalContentColor provides if (selected) colors.onAccent else colors.ink,
                LocalTextStyle provides CutType.rowSmall,
            ) { content() }
        }
    }
}

/** The one thing to do: [label] in a panel and, beside it, [number] in another; one button. [between] two panels it leans at both ends. */
@Composable
fun CutMainButton(
    label: String,
    number: String?,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fills: Boolean = true,
    height: Dp = 56.dp,
    enabled: Boolean = true,
    between: Boolean = false,
    style: TextStyle = CutType.heading,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    // Pressed, the gutter closes
    val closed = animateFloatAsState(if (pressed) 1f else 0f, cutSpec(90), label = "gutter")
    val lean = leanOf(height)
    Row(
        modifier = modifier
            .combinedClickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .height(IntrinsicSize.Min),
        horizontalArrangement = gutterOf(height),
    ) {
        Box(
            modifier = (if (fills) Modifier.weight(1f) else Modifier)
                .fillMaxHeight()
                .heightIn(min = height)
                .panel(container, start = between, end = between || number != null)
                .padding(
                    start = if (between) lean + 6.dp else PageMargin,
                    end = lean + 8.dp,
                    top = 6.dp,
                    bottom = 6.dp,
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                label,
                color = content,
                style = style.fitted(label),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (number == null) return@Row
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .drawWithCache {
                    val path = Path()
                    onDrawBehind {
                        path.rewind()
                        path.panel(
                            -Gutter.toPx() * closed.value,
                            0f,
                            size.width,
                            size.height,
                            leanPx(size.height),
                            end = between,
                        )
                        leftToRight { drawPath(path, container) }
                    }
                }
                .widthIn(min = 72.dp)
                .padding(start = lean + 6.dp, end = if (between) lean + 6.dp else 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                color = content,
                style = style.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

/** Any other button: one panel. */
@Composable
fun CutButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    on: Boolean = false,
    start: Boolean = true,
    end: Boolean = true,
    height: Dp = 48.dp,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = lookColors
    val content = if (on) colors.bg else colors.ink
    val shape = remember(start, end) { PanelShape(start, end) }
    val lean = leanOf(height)
    Row(
        modifier = modifier
            .clip(shape)
            .panel(if (on) colors.ink else colors.tone, start, end)
            .combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .heightIn(min = height)
            .padding(start = if (start) lean / 2 + 8.dp else 12.dp, end = if (end) lean / 2 + 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        icon?.let {
            Icon(it, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(18.dp), tint = content)
        }
        Text(
            label,
            color = content,
            style = CutType.rowSmall.fitted(label),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Two panels: the one on the side it stands is filled, in accent for on. */
@Composable
internal fun SwitchPanels(checked: Boolean, enabled: Boolean, modifier: Modifier) {
    val colors = lookColors
    val on = animateFloatAsState(if (checked) 1f else 0f, cutSpec(), label = "switch")
    Box(
        modifier
            .size(52.dp, 26.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .drawWithCache {
                val lean = leanPx(size.height)
                val gap = 3.dp.toPx()
                val room = size.width - lean - gap
                val start = Path()
                val end = Path()
                onDrawBehind {
                    val at = on.value
                    val width = room * (WIDE + (1f - 2 * WIDE) * at)
                    start.rewind()
                    start.panel(0f, 0f, width + lean, size.height, lean)
                    end.rewind()
                    end.panel(width + gap, 0f, size.width, size.height, lean)
                    leftToRight {
                        drawPath(start, lerp(colors.ink.copy(alpha = 0.5f), colors.tone, at))
                        drawPath(end, lerp(colors.tone, colors.accent, at))
                    }
                }
            },
    )
}

/** A tick box, or one of several choices, as a panel. */
@Composable
internal fun MarkPanel(mark: LookMark, enabled: Boolean, modifier: Modifier) {
    val colors = lookColors
    val on = animateFloatAsState(if (mark.isOn) 1f else 0f, cutSpec(120), label = "mark")
    // Its last sign, while it goes
    val sign = remember { arrayOf(mark) }
    if (mark.isOn) sign[0] = mark
    Box(
        modifier
            .size(24.dp, 22.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .drawWithCache {
                val line = 2.dp.toPx()
                val lean = leanPx(size.height)
                val frame = Path().apply {
                    panel(line / 2, line / 2, size.width - line / 2, size.height - line / 2, lean)
                }
                val whole = Path().apply { panel(0f, 0f, size.width, size.height, lean) }
                val inset = 6.dp.toPx()
                val core = Path().apply {
                    panel(inset, inset, size.width - inset, size.height - inset, lean / 2)
                }
                val middle = size.width / 2
                val check = Path().apply {
                    moveTo(middle - 5.5.dp.toPx(), size.height * 0.52f)
                    lineTo(middle - 1.5.dp.toPx(), size.height * 0.72f)
                    lineTo(middle + 5.5.dp.toPx(), size.height * 0.28f)
                }
                val cross = Path().apply {
                    moveTo(middle - 4.dp.toPx(), size.height * 0.5f)
                    lineTo(middle + 4.dp.toPx(), size.height * 0.5f)
                }
                val stroke = Stroke(2.5.dp.toPx())
                onDrawBehind {
                    drawMark(on.value, sign[0], frame, whole, core, check, cross, stroke, colors)
                }
            },
    )
}

private fun DrawScope.drawMark(
    on: Float,
    sign: LookMark,
    frame: Path,
    whole: Path,
    core: Path,
    check: Path,
    cross: Path,
    stroke: Stroke,
    colors: LookColors,
) {
    val fill = if (sign == LookMark.NOT) colors.ink else colors.accent
    val onFill = if (sign == LookMark.NOT) colors.bg else colors.onAccent
    leftToRight {
        if (on < 1f || sign.isChoice) {
            drawPath(frame, lerp(colors.mid, if (sign.isChoice) fill else colors.mid, on), style = Stroke(2.dp.toPx()))
        }
        if (sign.isChoice) {
            drawPath(core, fill, alpha = on)
            return@leftToRight
        }
        drawPath(whole, fill, alpha = on)
    }
    if (sign.isChoice) return
    // A tick isn't mirrored
    drawPath(if (sign == LookMark.NOT) cross else check, onFill, alpha = on, style = stroke)
}

/** The height of tabs and categories. */
val TabHeight = 38.dp

/** The share of the switch's wide panel, the one it stands on. */
private const val WIDE = 0.56f
