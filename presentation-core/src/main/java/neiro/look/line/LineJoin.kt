package neiro.look.line

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Where upright lines stand in the window, at the left and right of a pane; a sheet over it is another [view]. */
private class PaneEdges(val view: View, private val outer: PaneEdges?) {
    var left by mutableStateOf<Float?>(null)
    var right by mutableStateOf<Float?>(null)

    fun leftmost(): Float? = left ?: outer?.leftmost()
    fun rightmost(): Float? = right ?: outer?.rightmost()
}

private val LocalPaneEdges = compositionLocalOf<PaneEdges?> { null }

/** Holds a pane with an upright line along its [start] or [end]: lines across it run into that ([meetsEdges]). */
@Composable
fun EdgedPane(start: Boolean, end: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val view = LocalView.current
    val outer = LocalPaneEdges.current
    val edges = remember(view, outer) { PaneEdges(view, outer) }
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val placed = Modifier.onGloballyPositioned {
        val x = it.positionInWindow().x
        edges.left = x.takeIf { if (ltr) start else end }
        edges.right = (x + it.size.width).takeIf { if (ltr) end else start }
    }
    Box(modifier.then(placed)) {
        CompositionLocalProvider(LocalPaneEdges provides edges) { content() }
    }
}

/**
 * Goes on what draws a line across a pane, at [cross] from its top: where that reaches a line along the pane's side, it
 * opens into it in a curve. The line goes on past what this is on when it [reaches] over its sides.
 */
@Composable
fun Modifier.meetsEdges(color: () -> Color, reaches: Boolean = false, cross: DrawScope.() -> Float): Modifier {
    val edges = LocalPaneEdges.current?.takeIf { it.view === LocalView.current } ?: return this
    // From its own sides to the pane's: the page may be on its way in
    var gaps by remember { mutableStateOf(Gaps(null, null)) }
    return onGloballyPositioned {
        val x = it.positionInWindow().x
        gaps =
            Gaps(
                edges.leftmost()?.let { edge ->
                    x - edge
                },
                edges.rightmost()?.let { edge -> edge - x - it.size.width },
            )
    }.drawWithContent {
        drawContent()
        gaps.left?.let { gap ->
            translate(left = if (reaches) -gap else 0f) { join(gap, reaches, 1f, cross(), color()) }
        }
        gaps.right?.let { gap ->
            translate(left = size.width + if (reaches) gap else 0f) { join(gap, reaches, -1f, cross(), color()) }
        }
    }
}

private data class Gaps(val left: Float?, val right: Float?)

@Composable
fun Modifier.meetsEdges(color: Color, reaches: Boolean = false, cross: DrawScope.() -> Float): Modifier =
    meetsEdges({ color }, reaches, cross)

/** From the upright line at 0 into the one at [cross], to the right for a [side] of 1, to the left for -1. */
private fun DrawScope.join(gap: Float, reaches: Boolean, side: Float, cross: Float, color: Color) {
    // Smaller on the way there
    val part = if (reaches) 1f else 1 - abs(gap) / 24.dp.toPx()
    if (part <= 0f || (reaches && gap < -1f)) return
    val thin = LineThin.toPx() / 2
    val along = 16.dp.toPx() * part * side
    val up = 10.dp.toPx() * part
    val path = Path().apply {
        moveTo(0f, cross - thin - up)
        quadraticTo(side * thin, cross - thin, along, cross - thin)
        lineTo(along, cross + thin)
        quadraticTo(side * thin, cross + thin, 0f, cross + thin + up)
        close()
    }
    drawPath(path, color)
}
