package neiro.look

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
            // The compat one also sets the old view flag, which hands out the insets again
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            window.insetsController?.setSystemBarsAppearance(if (isDarkOnLight) light else 0, light)
        } else {
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = isDarkOnLight
        }
    }
}
