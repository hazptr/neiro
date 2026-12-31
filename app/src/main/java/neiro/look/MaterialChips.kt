package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.roundedfilled.Error
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA

@Composable
internal fun MaterialChip(chip: LookChip) {
    val colors = MaterialTheme.colorScheme
    val shape = FilterChipDefaults.shape
    val (ground, content) = when {
        chip.warning || chip.struckThrough ->
            Modifier.background(colors.errorContainer) to colors.onErrorContainer

        chip.selected -> Modifier.background(colors.secondaryContainer) to colors.onSecondaryContainer

        else -> Modifier.border(1.dp, colors.outlineVariant, shape) to colors.onSurfaceVariant
    }
    // With an icon: 8 + 18 + 8 before the label and 16 after; in its room while it's off the same 50, split evenly
    val (start, end) = when {
        chip.label.isEmpty() -> 12.dp to 12.dp
        chip.icon != null -> 8.dp to 16.dp
        chip.hasIconRoom -> 25.dp to 25.dp
        else -> 16.dp to 16.dp
    }
    Row(
        modifier = Modifier
            .alpha(if (chip.enabled) 1f else DISABLED_ALPHA)
            .clip(shape)
            .then(ground)
            .chipTouch(chip)
            .heightIn(min = FilterChipDefaults.Height)
            .padding(start = start, end = end, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chip.icon?.let { Icon(it, null, Modifier.size(FilterChipDefaults.IconSize), tint = content) }
        if (chip.label.isNotEmpty()) {
            Text(
                text = chip.label,
                color = content,
                style = MaterialTheme.typography.labelLarge,
                textDecoration = if (chip.struckThrough) TextDecoration.LineThrough else null,
                maxLines = 1,
            )
        }
    }
}

/** What a list shows. Selected, it's filled with a tint of the primary colour, which holds up in every theme. */
@Composable
internal fun MaterialPill(chip: LookChip) {
    val colors = MaterialTheme.colorScheme
    val ground = if (chip.selected) {
        Modifier.background(colors.primary.copy(alpha = 0.12f).compositeOver(colors.surface))
    } else {
        Modifier.border(1.dp, colors.outlineVariant, CircleShape)
    }
    val (start, end) = when {
        // Round
        chip.label.isEmpty() -> 11.dp to 11.dp

        else -> (if (chip.icon != null) 8.dp else 16.dp) to (if (chip.note != null) 8.dp else 16.dp)
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .then(ground)
            .chipTouch(chip)
            .heightIn(min = 40.dp)
            .padding(start = start, end = end),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chip.icon?.let {
            val tint = if (chip.selected) colors.primary else colors.onSurfaceVariant
            Icon(it, null, Modifier.size(FilterChipDefaults.IconSize), tint)
        }
        if (chip.label.isNotEmpty()) {
            Text(
                text = chip.label,
                modifier = Modifier.widthIn(max = chip.maxWidth),
                color = if (chip.selected) colors.onSurface else colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (chip.selected) FontWeight.SemiBold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        chip.note?.let { Icon(MaterialSymbols.RoundedFilled.Error, it, Modifier.size(16.dp), colors.error) }
    }
}

/** A rounded tonal row: [leading], [label], a chevron. */
@Composable
internal fun MaterialSeriesLink(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    leading: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** A chip while it is on, the user's own filled. */
@Composable
internal fun MaterialEditedWord(text: AnnotatedString, isOn: Boolean, isOwn: Boolean) {
    val colors = MaterialTheme.colorScheme
    val shape = FilterChipDefaults.shape
    val ground = when {
        !isOn -> Modifier
        isOwn -> Modifier.background(colors.secondaryContainer, shape)
        else -> Modifier.border(1.dp, colors.outlineVariant, shape)
    }
    Text(
        text = text,
        modifier = ground.padding(horizontal = 12.dp, vertical = 6.dp),
        color = when {
            !isOn -> colors.onSurfaceVariant
            isOwn -> colors.onSecondaryContainer
            else -> colors.onSurface
        },
        style = MaterialTheme.typography.labelLarge,
        textDecoration = if (isOn) null else TextDecoration.LineThrough,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
