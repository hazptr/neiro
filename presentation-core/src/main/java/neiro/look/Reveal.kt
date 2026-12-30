package neiro.look

import android.os.Build
import android.view.View
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireView
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp

/** How a look opens something, in [millis]: what is uncovered of it, and the line that is drawn. */
interface Reveal {
    val millis: Int

    /** Draws the content as it is [spent] ms after the first frame; from [millis] on that is how it stays. */
    fun ContentDrawScope.draw(spent: Float)
}

/**
 * Opens what this is on as [how] says. It has its size, and can be touched, from the first frame: only the clip and the
 * line change, over a layer that isn't drawn again. The time starts with the first frame drawn, or in [withWindow], one that
 * opens with this, once that can be seen: Android shows it some frames after it is drawn.
 */
fun Modifier.reveal(how: Reveal, withWindow: Boolean = false): Modifier =
    graphicsLayer {}.then(RevealElement(how, withWindow)).graphicsLayer {}

private data class RevealElement(private val how: Reveal, private val withWindow: Boolean) :
    ModifierNodeElement<RevealNode>() {
    override fun create() = RevealNode(how, withWindow)

    override fun update(node: RevealNode) {
        node.how = how
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "reveal"
        properties["how"] = how
    }
}

private class RevealNode(var how: Reveal, private val withWindow: Boolean) :
    Modifier.Node(),
    DrawModifierNode {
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
        // Never an empty first frame
        spent = FRAME_MS
        val shown = if (withWindow) WindowShown(requireView()) else null
        val job = eachDraw { millis ->
            if (shown?.after(millis) == false) return@eachDraw true
            spent += millis
            spent < how.millis
        }
        if (job == null) spent = Float.POSITIVE_INFINITY
    }

    private companion object {
        const val NOT_DRAWN = -1f
    }
}

/** Whether the window [view] is in can be seen, asked while its first frames are drawn. */
private class WindowShown(view: View) {
    @Volatile
    private var isSent = false
    private var waited = 0f

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Of the frame after the one being drawn: with the first the window is only asked for
            view.viewTreeObserver.registerFrameCommitCallback { isSent = true }
        }
    }

    /** [millis] more. */
    fun after(millis: Float): Boolean {
        if (isSent) return true
        waited += millis
        return waited > MOST_MS
    }

    private companion object {
        const val MOST_MS = 60f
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
