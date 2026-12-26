package neiro.look

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.LayoutDirection

// What every look draws and moves with

/** How things move: off at once and slowly to their place, never past it. */
val LookEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** Runs [draw] mirrored in right-to-left layouts, so everything starts where reading does. */
inline fun DrawScope.fromStart(draw: DrawScope.() -> Unit) {
    if (layoutDirection == LayoutDirection.Ltr) {
        draw()
    } else {
        drawContext.canvas.save()
        drawContext.transform.scale(-1f, 1f, center)
        draw()
        drawContext.canvas.restore()
    }
}

/** Whether the system's animations are off: loops then stand still. */
@Composable
fun rememberStill(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}
