package neiro.look

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Chips on one line. Where they don't fit (large text), they scroll sideways, the cut edge fading out. */
@Composable
internal fun ScrollingChipRow(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    Row(
        modifier = modifier
            .fadesOn(scroll)
            .horizontalScroll(scroll)
            // TalkBack wants a chip at the foot or top of what scrolls brought further in first, and stops there for good
            .padding(horizontal = contentPadding, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

/**
 * A filter chip, in 48 of height. With an [icon], shown while [selected] (always with [alwaysShowIcon]), the chip keeps
 * its width either way where it can. Takes a long press when [onLongClick] is given.
 */
@Composable
internal fun SheetChip(
    label: String,
    selected: Boolean,
    role: Role,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    alwaysShowIcon: Boolean = false,
    struckThrough: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) = Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
    appLook.chip(
        LookChip(
            label = label,
            role = role,
            onClick = onClick,
            selected = selected,
            modifier = modifier,
            enabled = enabled,
            icon = icon.takeIf { selected || alwaysShowIcon },
            hasIconRoom = icon != null,
            struckThrough = struckThrough,
            onLongClick = onLongClick,
            onLongClickLabel = onLongClickLabel,
        ),
    )
}
