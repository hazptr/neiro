package neiro.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableMenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Selected and checked menu items in the secondary container, as the app marks selected chips and tabs. Material's
 * default, the tertiary container, is the Downloaded badge's green in the default theme.
 */
@Composable
fun selectedMenuItemColors(): SelectableMenuItemColors {
    val colours = MaterialTheme.colorScheme
    return MenuDefaults.selectableItemColors(
        // Of the menu's ground
        containerColor = Color.Transparent,
        selectedContainerColor = colours.secondaryContainer,
        selectedTextColor = colours.onSecondaryContainer,
        selectedLeadingIconColor = colours.onSecondaryContainer,
        selectedTrailingContentColor = colours.onSecondaryContainer,
    )
}
