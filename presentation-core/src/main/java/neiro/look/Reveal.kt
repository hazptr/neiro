package neiro.look

import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** How a look opens something, in [millis]: what is uncovered of it, and the line that is drawn. */
interface Reveal {
    val millis: Int

    /** Draws the content as it is [spent] ms after the first frame; from [millis] on that is how it stays. */
    fun ContentDrawScope.draw(spent: Float)
}

/**
 * Opens what this is on as [how] says. It has its size, and can be touched, from the first frame: only the clip and the
 * line change, over a layer that isn't drawn again. The time starts with the first frame drawn, so a window that takes
 * long to build loses nothing of it.
 */
fun Modifier.reveal(how: Reveal): Modifier = graphicsLayer {}.then(RevealElement(how)).graphicsLayer {}

private data class RevealElement(private val how: Reveal) : ModifierNodeElement<RevealNode>() {
    override fun create() = RevealNode(how)

    override fun update(node: RevealNode) {
        node.how = how
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "reveal"
        properties["how"] = how
    }
}

private class RevealNode(var how: Reveal) : Modifier.Node(), DrawModifierNode {
    private var spent = NOT_DRAWN

    override fun ContentDrawScope.draw() {
        if (spent == NOT_DRAWN) begin()
        with(how) { draw(spent) }
    }

    override fun onReset() {
        spent = NOT_DRAWN
    }

    override fun onDetach() {
        // Its frames end here: what is moved to another place midway is open there
        if (spent != NOT_DRAWN) spent = Float.POSITIVE_INFINITY
    }

    private fun begin() {
        if (coroutineScope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f) {
            spent = Float.POSITIVE_INFINITY
            return
        }
        // Never an empty first frame
        spent = FRAME_MS
        coroutineScope.launch {
            eachFrame { millis ->
                spent += millis
                invalidateDraw()
                spent < how.millis
            }
        }
    }

    private companion object {
        const val NOT_DRAWN = -1f
    }
}

/** How much of [millis] is done [spent] ms after its start, as the looks move. */
fun doneOf(spent: Float, millis: Int): Float = LookEasing.transform((spent / millis).coerceIn(0f, 1f))

/** Only seen better and better, as Android's messages. */
class FadeIn(override val millis: Int) : Reveal {
    private val paint = Paint()

    override fun ContentDrawScope.draw(spent: Float) {
        if (spent >= millis) return drawContent()
        // With its shadow
        val over = 24.dp.toPx()
        paint.alpha = spent / millis
        drawContext.canvas.withSaveLayer(Rect(-over, -over, size.width + over, size.height + over), paint) {
            drawContent()
        }
    }
}
