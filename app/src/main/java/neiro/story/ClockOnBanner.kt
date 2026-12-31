package neiro.story

import android.os.Build
import android.view.Window
import android.view.WindowInsetsController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Light clock while it is over a series banner. Only the icons change: enableEdgeToEdge lays out the whole window
 * again, which drops a frame each time the top bar comes or goes. Runs after the effect that calls it.
 */
@Composable
fun ClockOnBanner(window: Window, background: Color, isDark: Boolean, isCovered: Boolean) {
    val view = LocalView.current
    val isOnBanner = SeriesOpening.isClockOnBanner && !isCovered
    LaunchedEffect(isOnBanner, background, isDark) {
        val isDarkOnLight = !isOnBanner && background.luminance() > 0.5
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // The compat one also sets the old view flag, which hands out the insets again. Android 11 stops reading that
            // flag for either bar once this is called, so it says both.
            val clock = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            val navigation = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(
                (if (isDarkOnLight) clock else 0) or (if (isDark) 0 else navigation),
                clock or navigation,
            )
        } else {
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = isDarkOnLight
        }
    }
}
