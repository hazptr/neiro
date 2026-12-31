package neiro.look.line

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import neiro.look.LookChip
import neiro.look.chipTouch
import neiro.look.lookColors

/** A row that leads on, as words. */
@Composable
internal fun LineSeriesLink(label: String, onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = LineMargin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.padding(start = 2.dp).size(20.dp),
            tint = lookColors.mid,
        )
    }
}

/** A word; on, it has the accent and the line under it. */
@Composable
internal fun LineChip(chip: LookChip) {
    val colors = lookColors
    val color = when {
        !chip.enabled -> colors.mid.copy(alpha = 0.5f)
        chip.warning -> MaterialTheme.colorScheme.error
        chip.selected -> colors.accent
        else -> colors.mid
    }
    Row(
        modifier = Modifier
            .chipTouch(chip)
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chip.icon?.let {
            Icon(it, null, Modifier.padding(end = if (chip.label.isEmpty()) 0.dp else 6.dp).size(18.dp), tint = color)
        }
        Text(
            text = chip.label,
            modifier = Modifier.drawBehind { if (chip.selected) wordLine(color) },
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (chip.selected) FontWeight(650) else FontWeight.Medium,
            color = color,
            textDecoration = if (chip.struckThrough) TextDecoration.LineThrough else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A word or an icon beside others, which isn't one of them; at the row's end ([isEnd]) as strong as a page's actions. */
@Composable
internal fun LineSideWord(chip: LookChip, isEnd: Boolean) {
    val colors = lookColors
    val color = when {
        chip.warning -> MaterialTheme.colorScheme.error
        chip.selected -> colors.accent
        isEnd -> colors.ink
        else -> colors.mid
    }
    Row(
        modifier = Modifier
            .chipTouch(chip)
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

/** The user's own in the accent. */
@Composable
internal fun LineEditedWord(text: AnnotatedString, isOn: Boolean, isOwn: Boolean) = Text(
    text = text,
    color = when {
        !isOn -> lookColors.mid
        isOwn -> lookColors.accent
        else -> lookColors.ink
    },
    style = MaterialTheme.typography.labelLarge,
    textDecoration = if (isOn) null else TextDecoration.LineThrough,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)
