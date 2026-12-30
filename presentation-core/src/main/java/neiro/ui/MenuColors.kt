package neiro.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableMenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import neiro.look.LocalLook
import neiro.look.Look

/**
 * Selected and checked menu items in the secondary container, as the app marks selected chips and tabs. Material's
 * default, the tertiary container, is the Downloaded badge's green in the default theme. In Material's dark themes as its
 * chosen tab: some have a secondary container that is the menu's own ground.
 */
@Composable
fun selectedMenuItemColors(): SelectableMenuItemColors {
    val (ground, ink) = chosenColors(LocalLook.current, MaterialTheme.colorScheme)
    return MenuDefaults.selectableItemColors(
        // Of the menu's ground
        containerColor = Color.Transparent,
        selectedContainerColor = ground,
        selectedTextColor = ink,
        selectedLeadingIconColor = ink,
        selectedTrailingContentColor = ink,
    )
}

/** What a chosen item in a menu lies on, and what is written on it. */
fun chosenColors(look: Look, scheme: ColorScheme): Pair<Color, Color> =
    if (look == Look.MATERIAL && scheme.surface.luminance() < 0.5f) {
        scheme.primary to scheme.onPrimary
    } else {
        scheme.secondaryContainer to scheme.onSecondaryContainer
    }
