package neiro.look

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How something shows that it is picked. */
abstract class PickMark(
    /** Its line is drawn or its panel cut out, once it is touched; 0: it only fades. */
    val drawMs: Int,
    /** It goes back the way it came; else it fades. */
    val isCutBack: Boolean = false,
) {

    /** Draws the content with the mark, [seen] and [drawn] from 0 to 1. */
    abstract fun ContentDrawScope.draw(seen: Float, drawn: Float)
}

/** A mark behind the content. */
fun pickMark(drawMs: Int, isCutBack: Boolean = false, draw: DrawScope.(seen: Float, drawn: Float) -> Unit): PickMark =
    object : PickMark(drawMs, isCutBack) {
        override fun ContentDrawScope.draw(seen: Float, drawn: Float) {
            draw(this, seen, drawn)
            drawContent()
        }
    }

/** A mark over the content. */
fun overMark(drawMs: Int, draw: DrawScope.(seen: Float, drawn: Float) -> Unit): PickMark =
    object : PickMark(drawMs) {
        override fun ContentDrawScope.draw(seen: Float, drawn: Float) {
            drawContent()
            draw(this, seen, drawn)
        }
    }

/** Marks a list's row while it [isPicked]. */
@Composable
fun Modifier.pickedRow(isPicked: Boolean): Modifier = picked(isPicked, LocalLookParts.current.pickedRow())

/** Material's: the theme's colour, only seen better and better. */
@Composable
internal fun materialPickedRow(): PickMark {
    val color = MaterialTheme.colorScheme.secondary.copy(alpha = if (isSystemInDarkTheme()) 0.16f else 0.22f)
    return remember(color) { pickMark(LookMotion.SWAP_MS) { seen, _ -> drawRect(color, alpha = seen) } }
}

/**
 * Shows [mark] while it [isPicked]. Only what a finger was on is drawn: of all the others, picked at once, it is simply
 * there. What comes on the screen picked already is so from the start.
 */
fun Modifier.picked(isPicked: Boolean, mark: PickMark): Modifier = this then PickedElement(isPicked, mark)

private data class PickedElement(private val isPicked: Boolean, private val mark: PickMark) :
    ModifierNodeElement<PickedNode>() {
    override fun create() = PickedNode(isPicked, mark)

    override fun update(node: PickedNode) = node.update(isPicked, mark)

    override fun InspectorInfo.inspectableProperties() {
        name = "picked"
        properties["isPicked"] = isPicked
    }
}

private class PickedNode(isPicked: Boolean, private var mark: PickMark) :
    Modifier.Node(),
    DrawModifierNode,
    PointerInputModifierNode {
    private var part = PickPart(isPicked)
    private var job: Job? = null
    private var isFresh = true
    private var isDown = false
    private var touchedAt: Long? = null

    fun update(isPicked: Boolean, mark: PickMark) {
        this.mark = mark
        invalidateDraw()
        if (isFresh || !isAttached) {
            part = PickPart(isPicked)
            return
        }
        if (isPicked == part.isPicked) return
        part.turn(isPicked, isTouched(), mark)
        job?.cancel()
        if (coroutineScope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return part.end()
        job = coroutineScope.launch {
            eachFrame { millis ->
                invalidateDraw()
                part.goOn(millis)
            }
        }
    }

    override fun ContentDrawScope.draw() {
        isFresh = false
        if (part.seen == 0f) return drawContent()
        with(mark) { draw(part.seen, part.drawn) }
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        isDown = pointerEvent.changes.any { it.pressed }
        touchedAt = System.nanoTime()
    }

    override fun onCancelPointerInput() {
        isDown = false
    }

    /** A finger is held on it, or was just now. */
    private fun isTouched() = isDown || touchedAt?.let { System.nanoTime() - it < JUST_NOW } == true

    override fun onReset() {
        isFresh = true
        touchedAt = null
    }

    override fun onDetach() {
        isDown = false
        part.end()
    }

    private companion object {
        /** From a finger's last sign to what it did, in ns. */
        const val JUST_NOW = 300_000_000L
    }
}

/** How much of a mark is there: [seen] through its fade, and [drawn] of its line or cut. */
class PickPart(isPicked: Boolean) {
    var isPicked = isPicked
        private set
    var seen = if (isPicked) 1f else 0f
        private set
    var drawn = seen
        private set
    private var seenFrom = seen
    private var drawnFrom = drawn
    private var seenMs = 0
    private var drawnMs = 0
    private var spent = 0f

    /** Goes the other way from where it is; without a touch it is only seen or not. */
    fun turn(isPicked: Boolean, isTouched: Boolean, mark: PickMark) {
        this.isPicked = isPicked
        spent = 0f
        seenFrom = seen
        seenMs = when {
            !isTouched -> LookMotion.GOES_MS
            isPicked -> LookMotion.SWAP_MS
            else -> LookMotion.AWAY_MS
        }
        drawnMs = when {
            !isTouched -> 0
            isPicked -> mark.drawMs
            mark.isCutBack -> LookMotion.AWAY_MS
            else -> 0
        }
        // What had only begun to fade goes on from there
        if (isPicked && seen == 0f) drawn = 0f
        if (drawnMs == 0 && isPicked) drawn = 1f
        drawnFrom = drawn
    }

    /** Whether there is more to do after these [millis]. */
    fun goOn(millis: Float): Boolean {
        spent += millis
        val goal = if (isPicked) 1f else 0f
        val isCut = drawnMs > 0 && !isPicked
        if (!isCut) seen = seenFrom + (goal - seenFrom) * (spent / seenMs).coerceAtMost(1f)
        if (drawnMs > 0) drawn = drawnFrom + (goal - drawnFrom) * doneOf(spent, drawnMs)
        if (spent < maxOf(if (isCut) 0 else seenMs, drawnMs)) return true
        end()
        return false
    }

    fun end() {
        seen = if (isPicked) 1f else 0f
        drawn = seen
    }
}
