package neiro.look.line

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import neiro.look.LookChip
import neiro.look.LookTab
import neiro.look.LookWords
import neiro.look.lookColors

/** The choices over a list, on the line as the library's categories are. */
@Composable
internal fun LineWords(words: LookWords, modifier: Modifier) {
    val colors = lookColors
    val place by animateFloatAsState(
        targetValue = (words.selected ?: 0).toFloat(),
        animationSpec = tween(LINE_MOVE_MS, easing = LineMove),
        label = "word",
    )
    Row(modifier.height(IntrinsicSize.Min)) {
        LineTabRow(
            tabs = words.words.map { LookTab(it.label, it.count) },
            place = { place },
            selected = words.selected ?: -1,
            onSelect = { words.words[it].onClick() },
            modifier = Modifier.weight(1f),
            margin = if (words.inSheet) 24.dp else LineMargin,
            onLongClick = { words.words[it].onLongClick },
            onLongClickLabel = words.words.firstNotNullOfOrNull { it.onLongClickLabel },
            itemModifier = { words.words[it].modifier },
            maxWidth = { words.words[it].maxWidth },
            trailing = { index -> words.words[index].note?.let { LineNote(it) } },
            before = {
                words.lead?.let {
                    SideWord(it, if (it.warning) MaterialTheme.colorScheme.error else colors.mid)
                }
            },
            after = { words.add?.let { SideWord(it, colors.mid) } },
        )
        words.end?.let { end ->
            SideWord(
                chip = end,
                color = if (end.selected) colors.accent else colors.ink,
                modifier = Modifier.fillMaxHeight().drawBehind {
                    restLine(0f, size.width, size.height - WordLine.toPx(), colors.rule)
                },
            )
        }
    }
}

/** A word or an icon beside the choices, which isn't one of them. */
@Composable
private fun SideWord(chip: LookChip, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .combinedClickable(
                role = Role.Button,
                onClickLabel = chip.onClickLabel,
                onLongClickLabel = chip.onLongClickLabel,
                onLongClick = chip.onLongClick,
                onClick = chip.onClick,
            )
            .semantics {
                chip.contentDescription?.let { contentDescription = it }
                if (chip.selected) selected = true
            }
            .heightIn(min = 48.dp)
            .padding(start = WordGap / 2, end = WordGap / 2, bottom = WordLine),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chip.icon?.let { Icon(it, null, Modifier.size(if (chip.label.isEmpty()) 24.dp else 18.dp), tint = color) }
        if (chip.label.isNotEmpty()) {
            Text(
                text = chip.label,
                modifier = Modifier.padding(start = 6.dp),
                color = color,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
        }
    }
}
