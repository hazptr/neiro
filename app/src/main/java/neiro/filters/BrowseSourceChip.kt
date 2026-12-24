package neiro.filters

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Error
import neiro.look.LookChip
import neiro.look.appLook

/**
 * A pill picking what the browse screen lists. Selected, it's filled with a tint of the primary colour over the
 * surface, which holds up in every theme.
 *
 * @param icon leads the label, null for none.
 * @param maxLabelWidth caps the label, which ellipsizes past it.
 * @param stateDescription what accessibility services read out as the chip's state besides selection.
 * @param warning shown as a small mark at the end, null for none.
 */
@Composable
fun BrowseSourceChip(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector?,
    label: String,
    modifier: Modifier = Modifier,
    maxLabelWidth: Dp = Dp.Unspecified,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    stateDescription: String? = null,
    warning: String? = null,
) {
    val look = LookChip(
        label = label,
        selected = selected,
        role = Role.Button,
        onClick = onClick,
        modifier = Modifier.semantics { if (stateDescription != null) this.stateDescription = stateDescription },
        enabled = true,
        icon = icon,
        dropdown = false,
        struckThrough = false,
        onLongClick = onLongClick,
        onLongClickLabel = onLongClickLabel,
        maxWidth = maxLabelWidth,
        note = warning,
    )
    if (appLook.chip(look)) return
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    // FilterChip has no long click, so a press held long enough is one, and the click it ends in is dropped
    var longClicked by remember { mutableStateOf(false) }
    if (onLongClick != null) {
        val currentOnLongClick by rememberUpdatedState(onLongClick)
        val haptic = LocalHapticFeedback.current
        val timeout = LocalViewConfiguration.current.longPressTimeoutMillis
        LaunchedEffect(interactionSource) {
            interactionSource.interactions.collectLatest {
                if (it is PressInteraction.Press) {
                    longClicked = false
                    delay(timeout)
                    longClicked = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnLongClick()
                }
            }
        }
    }
    FilterChip(
        selected = selected,
        onClick = { if (longClicked) longClicked = false else onClick() },
        interactionSource = interactionSource,
        label = {
            Text(
                text = label,
                modifier = Modifier.widthIn(max = maxLabelWidth),
                fontWeight = if (selected) FontWeight.SemiBold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier
            .heightIn(min = 40.dp)
            .semantics {
                if (onLongClick != null) {
                    onLongClick(label = onLongClickLabel) {
                        onLongClick()
                        true
                    }
                }
                if (stateDescription != null) this.stateDescription = stateDescription
            },
        leadingIcon = icon?.let {
            { Icon(imageVector = it, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        },
        trailingIcon = warning?.let {
            {
                Icon(
                    imageVector = MaterialSymbols.RoundedFilled.Error,
                    contentDescription = it,
                    modifier = Modifier.size(16.dp),
                    tint = colors.error,
                )
            }
        },
        shape = CircleShape,
        colors = FilterChipDefaults.filterChipColors(
            labelColor = colors.onSurfaceVariant,
            iconColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primary.copy(alpha = 0.12f).compositeOver(colors.surface),
            selectedLabelColor = colors.onSurface,
            selectedLeadingIconColor = colors.primary,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = colors.outlineVariant,
            selectedBorderWidth = 0.dp,
        ),
    )
}

/**
 * A round button in the look of [BrowseSourceChip], showing only an icon.
 */
@Composable
fun BrowseSourceIconChip(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .then(
                if (selected) {
                    Modifier.background(colors.primary.copy(alpha = 0.12f).compositeOver(colors.surface))
                } else {
                    Modifier.border(1.dp, colors.outlineVariant, CircleShape)
                },
            )
            .clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
            .semantics {
                this.contentDescription = contentDescription
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(FilterChipDefaults.IconSize),
            tint = if (selected) colors.primary else colors.onSurfaceVariant,
        )
    }
}
