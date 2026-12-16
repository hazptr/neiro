package neiro.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The space a bar floating over the screen's bottom edge takes, navigation bar included. Screens draw under it and
 * keep their content clear of it the way they do of the system bars; `Scaffold` adds it to its content insets.
 */
val LocalFloatingBarInsets = staticCompositionLocalOf { WindowInsets(0) }
