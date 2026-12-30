package eu.kanade.presentation.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CheckableDropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowRight
import mihon.icons.materialsymbols.rounded.Check
import neiro.look.DropdownMenuPopup
import neiro.ui.selectedMenuItemColors
import androidx.compose.material3.DropdownMenuItem as ComposeDropdownMenuItem

// Material 3 menu width limits
private val MenuMinWidth = 112.dp
private val MenuMaxWidth = 280.dp

// Keeps the items' rounded highlight off the container's edge
private val MenuItemInset = 4.dp

// Material's DropdownMenu padding above the first and below the last item
private val MenuVerticalPadding = 8.dp

/**
 * DropdownMenu but overlaps anchor, in Material 3's rounded menu container, kept 8 dp off the screen's sides.
 */
@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(8.dp, (-56).dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    val ground = neiro.look.lookMenuGround(MenuDefaults.groupStandardContainerColor)
    // Material's own positioning, plus its 8 dp horizontal window margin (the classic DropdownMenu uses none)
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        popupPositionProvider = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
            dropdownMenuAnchorPosition = MenuAnchorPosition.Below,
            offset = offset,
        ),
        properties = properties,
    ) {
        Surface(
            shape = MenuDefaults.standaloneGroupShape,
            color = ground,
            tonalElevation = MenuDefaults.TonalElevation,
            shadowElevation = MenuDefaults.ShadowElevation,
        ) {
            Column(
                modifier = modifier
                    .sizeIn(minWidth = MenuMinWidth, maxWidth = MenuMaxWidth)
                    .padding(horizontal = MenuItemInset, vertical = MenuVerticalPadding)
                    .width(IntrinsicSize.Max)
                    .verticalScroll(scrollState),
                content = content,
            )
        }
    }
}

/**
 * A menu item with a leading [icon], in Material 3's rounded item shape.
 */
@Composable
fun DropdownMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    ComposeDropdownMenuItem(
        onClick = onClick,
        text = text,
        shape = MenuDefaults.standaloneItemShape,
        modifier = modifier,
        leadingIcon = { MenuIcon(icon) },
        trailingContent = trailingIcon,
        enabled = enabled,
    )
}

/**
 * One option of a group, highlighted when [isChecked]. Without an [icon] the selected option shows a check.
 */
@Composable
fun RadioMenuItem(
    text: @Composable () -> Unit,
    isChecked: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    SelectableDropdownMenuItem(
        selected = isChecked,
        onClick = onClick,
        text = text,
        shapes = MenuDefaults.itemShapes(),
        modifier = modifier,
        leadingIcon = { if (icon != null) MenuIcon(icon) else Spacer(Modifier.size(MenuDefaults.LeadingIconSize)) },
        selectedLeadingIcon = { MenuIcon(icon ?: MaterialSymbols.Rounded.Check) },
        colors = selectedMenuItemColors(),
    )
}

/**
 * An on/off item, highlighted while [checked].
 */
@Composable
fun CheckMenuItem(
    text: @Composable () -> Unit,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leadingIcon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    CheckableDropdownMenuItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        text = text,
        shapes = MenuDefaults.itemShapes(),
        modifier = modifier,
        leadingIcon = leadingIcon,
        checkedLeadingIcon = leadingIcon,
        trailingContent = { if (checked) MenuIcon(MaterialSymbols.Rounded.Check) },
        colors = selectedMenuItemColors(),
    )
}

@Composable
fun NestedMenuItem(
    text: @Composable () -> Unit,
    icon: ImageVector,
    children: @Composable ColumnScope.(() -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var nestedExpanded by remember { mutableStateOf(false) }
    val closeMenu = { nestedExpanded = false }

    Box {
        DropdownMenuItem(
            text = text,
            onClick = { nestedExpanded = true },
            icon = icon,
            trailingIcon = {
                Icon(
                    imageVector = MaterialSymbols.AutoMirroredRounded.ArrowRight,
                    contentDescription = null,
                )
            },
        )

        DropdownMenu(
            expanded = nestedExpanded,
            onDismissRequest = closeMenu,
            modifier = modifier,
        ) {
            children(closeMenu)
        }
    }
}

@Composable
private fun MenuIcon(icon: ImageVector) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize))
}
