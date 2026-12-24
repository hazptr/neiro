package neiro.look.line

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.ArrowDropDown
import mihon.icons.materialsymbols.roundedfilled.Error
import neiro.look.LookChip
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
    val said = chip.contentDescription
    Row(
        modifier = Modifier
            .combinedClickable(
                enabled = chip.enabled,
                role = chip.role,
                onClickLabel = chip.onClickLabel,
                onLongClickLabel = chip.onLongClickLabel,
                onLongClick = chip.onLongClick,
                onClick = chip.onClick,
            )
            .semantics {
                if (said != null) contentDescription = said
                if (chip.selected) selected = true
            }
            .then(chip.modifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chip.icon?.let {
            Icon(it, null, Modifier.padding(end = if (chip.label.isEmpty()) 0.dp else 6.dp).size(18.dp), tint = color)
        }
        Text(
            text = chip.label,
            modifier = Modifier
                .widthIn(max = chip.maxWidth)
                .drawBehind { if (chip.selected) wordLine(color) },
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (chip.selected) FontWeight(650) else FontWeight.Medium,
            color = color,
            textDecoration = if (chip.struckThrough) TextDecoration.LineThrough else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        chip.count?.let {
            Text(it.toString(), Modifier.padding(start = 6.dp), colors.mid, style = MaterialTheme.typography.bodySmall)
        }
        chip.note?.let { LineNote(it) }
        if (chip.dropdown) Icon(MaterialSymbols.Rounded.ArrowDropDown, null, Modifier.size(18.dp), tint = color)
    }
}

/** Something isn't right with the word before it. */
@Composable
internal fun LineNote(said: String) {
    Icon(
        MaterialSymbols.RoundedFilled.Error,
        contentDescription = said,
        modifier = Modifier.padding(start = 6.dp).size(16.dp),
        tint = MaterialTheme.colorScheme.error,
    )
}
