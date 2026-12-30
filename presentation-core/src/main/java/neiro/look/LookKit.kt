package neiro.look

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// What every look draws and moves with

/** How things move: off at once and slowly to their place, never past it. */
val LookEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** Runs [draw] mirrored in right-to-left layouts, so everything starts where reading does; [isTurned] where it ends. */
inline fun DrawScope.fromStart(isTurned: Boolean = false, draw: DrawScope.() -> Unit) {
    if ((layoutDirection == LayoutDirection.Ltr) != isTurned) {
        draw()
    } else {
        drawContext.canvas.save()
        drawContext.transform.scale(-1f, 1f, center)
        draw()
        drawContext.canvas.restore()
    }
}

/** Whether loops stand still: the system's animations are off, or the tab this is on is out of sight. */
@Composable
fun rememberStill(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val isOff = remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    return isOff || !LocalTabSeen.current
}

/** Material's ring for work of unknown length. It turns for as long as it is there, so it isn't in a tab out of sight. */
@Composable
fun WorkingRing(modifier: Modifier = Modifier, strokeWidth: Dp = ProgressIndicatorDefaults.CircularStrokeWidth) {
    if (LocalTabSeen.current) {
        CircularProgressIndicator(
            modifier,
            strokeWidth = strokeWidth,
        )
    } else {
        Spacer(modifier.size(40.dp))
    }
}

/** This icon the other way round in right-to-left layouts; the packs' own icons don't turn. */
internal fun ImageVector.mirrored(): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = defaultWidth,
    defaultHeight = defaultHeight,
    viewportWidth = viewportWidth,
    viewportHeight = viewportHeight,
    autoMirror = true,
).apply { addPaths(root) }.build()

private fun ImageVector.Builder.addPaths(group: VectorGroup) {
    group.forEach { node ->
        when (node) {
            is VectorGroup -> addPaths(node)

            is VectorPath -> {
                val _ = addPath(node.pathData, node.pathFillType, fill = node.fill)
            }
        }
    }
}
