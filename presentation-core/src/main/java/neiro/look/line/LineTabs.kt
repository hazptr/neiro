package neiro.look.line

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import neiro.look.LookColors
import neiro.look.LookTab
import neiro.look.lookColors

/**
 * Words on the line, which swells under the one at [place] (its index, with the part of the way to the next). The line
 * runs across the whole width, [margin] is before the first word. With a [selected] of -1 it lies still. [before] and
 * [after] are round the words and scroll with them.
 */
@Composable
fun LineTabRow(
    tabs: List<LookTab>,
    place: () -> Float,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    margin: Dp = LineMargin,
    scroll: ScrollState = rememberScrollState(),
    onLongClick: (Int) -> (() -> Unit)? = { null },
    onLongClickLabel: String? = null,
    itemModifier: (Int) -> Modifier = { Modifier },
    maxWidth: (Int) -> Dp = { Dp.Unspecified },
    trailing: @Composable (Int) -> Unit = {},
    before: @Composable RowScope.() -> Unit = {},
    after: @Composable RowScope.() -> Unit = {},
) {
    val colors = lookColors
    // The words' places along the row, from its left: start and end
    val words = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    LaunchedEffect(selected, words[selected], scroll.maxValue) {
        val (from, to) = words[selected] ?: return@LaunchedEffect
        val middle = ((from + to) / 2).toInt()
        val target = middle - scroll.viewportSize / 2
        scroll.animateScrollTo(target.coerceIn(0, scroll.maxValue))
    }
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .fillMaxWidth()
            .meetsEdges(colors.rule) { size.height - WordLine.toPx() }
            .drawBehind {
                if (selected < 0) {
                    return@drawBehind restLine(0f, size.width, size.height - WordLine.toPx(), colors.rule)
                }
                val at = place()
                val first = at.toInt().coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
                val a = words[first]
                val b = words[first + 1] ?: a
                if (a == null || b == null) {
                    return@drawBehind restLine(0f, size.width, size.height - WordLine.toPx(), colors.rule)
                }
                val part = at - first
                val offset = if (rtl) (scroll.maxValue - scroll.value) else scroll.value
                val from = a.first + (b.first - a.first) * part - offset
                val to = a.second + (b.second - a.second) * part - offset
                wordLine(from, to, colors)
            }
            .horizontalScroll(scroll)
            .selectableGroup(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = margin - WordGap / 2),
        ) {
            before()
            tabs.forEachIndexed { index, tab ->
                val on = index == selected
                Box(
                    modifier = itemModifier(index)
                        .onPlaced {
                            val start = it.positionInParent().x + with(density) { margin.toPx() }
                            words[index] = start to start + it.size.width - with(density) { WordGap.toPx() }
                        }
                        .semantics { this.selected = on }
                        .combinedClickable(
                            role = Role.Tab,
                            onLongClick = onLongClick(index),
                            onLongClickLabel = onLongClickLabel.takeIf { onLongClick(index) != null },
                        ) { onSelect(index) }
                        .heightIn(min = 48.dp)
                        .padding(start = WordGap / 2, end = WordGap / 2, bottom = WordLine),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.widthIn(max = maxWidth(index))) {
                            val style = MaterialTheme.typography.titleMedium
                            // The selected word is bolder: its width is kept for all, or the words move about
                            Text(
                                text = tab.text,
                                modifier = Modifier.clearAndSetSemantics {},
                                color = Color.Transparent,
                                style = style,
                                maxLines = 1,
                            )
                            Text(
                                text = tab.text,
                                color = if (on) colors.ink else colors.mid,
                                style = style,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight(450),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        tab.count?.let {
                            Text(
                                text = it.toString(),
                                modifier = Modifier.padding(start = 6.dp),
                                color = colors.mid,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        trailing(index)
                    }
                }
            }
            after()
        }
    }
}

/** The line under a row of words, swelling under the one [from] here [to] there. */
fun DrawScope.wordLine(from: Float, to: Float, colors: LookColors) {
    val cross = size.height - WordLine.toPx()
    val centre = (from + to) / 2
    // Half the word, so the end of the swell is where the word ends
    val spread = (to - from) / 2 + 8.dp.toPx()
    val left = centre - spread * 1.5f
    val right = centre + spread * 1.5f
    restLine(0f, size.width, cross, colors.rule)
    drawPath(
        Path().apply {
            line(left.coerceAtLeast(0f), right.coerceAtMost(size.width), cross, 3.dp.toPx()) {
                swell(it, centre, LineThin.toPx() / 2, 4.dp.toPx(), spread * 0.72f)
            }
        },
        Brush.horizontalGradient(
            0f to colors.rule,
            0.2f to colors.ink,
            0.8f to colors.ink,
            1f to colors.rule,
            startX = left,
            endX = right,
        ),
    )
}

/** Between two words. */
val WordGap = 22.dp

/** How far above the row's foot the line lies, half the thickest swell under it. */
val WordLine = 7.dp
