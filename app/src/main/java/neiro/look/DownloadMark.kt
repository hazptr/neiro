package neiro.look

import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import neiro.look.LookMotion.Companion.FILL_MS
import neiro.look.LookMotion.Companion.SWAP_MS
import neiro.look.LookMotion.Companion.TICK_MS

/** Where a chapter's download is. */
internal enum class DownloadStep { NONE, WAITS, RUNS, DONE }

/** How a look draws a download in a square of 24 dp: an arrow over what fills up, which turns into a tick. */
internal abstract class DownloadMark(val colors: LookColors) {
    protected val path = Path()

    /** The arrow there is while nothing is downloaded, in [color]. */
    abstract fun DrawScope.none(color: Color)

    /** The arrow over what is filled up to [share]. */
    abstract fun DrawScope.filled(share: Float, color: Color)

    /** The tick, [part] of the way out of what was filled, or as it stays. */
    abstract fun DrawScope.tick(part: Float, color: Color)
}

/** What all rows share, made again for other colors only. */
internal class PerColors<T : Any>(private val make: (LookColors) -> T) {
    private var made: Pair<LookColors, T>? = null

    fun of(colors: LookColors): T =
        (made?.takeIf { it.first == colors } ?: (colors to make(colors)).also { made = it }).second
}

/** Draws [mark] where a download is at [step], [share] of it. It only moves while it is on the screen and changes. */
internal fun Modifier.downloadMark(mark: DownloadMark, step: DownloadStep, share: Float, color: Color): Modifier =
    this then DownloadElement(mark, step, share, color)

private data class DownloadElement(
    private val mark: DownloadMark,
    private val step: DownloadStep,
    private val share: Float,
    private val color: Color,
) : ModifierNodeElement<DownloadNode>() {
    override fun create() = DownloadNode(mark, step, share, color)

    override fun update(node: DownloadNode) = node.update(mark, step, share, color)

    override fun InspectorInfo.inspectableProperties() {
        name = "downloadMark"
        properties["step"] = step
        properties["share"] = share
    }
}

private class DownloadNode(
    private var mark: DownloadMark,
    private var step: DownloadStep,
    private var goal: Float,
    private var color: Color,
) : Modifier.Node(),
    DrawModifierNode {
    private var share = goal
    private var risen = 1f

    /** Of the accent a tick comes in, before it is as quiet as the others. */
    private var fresh = 0f
    private var isReused = false
    private var job: Job? = null

    fun update(mark: DownloadMark, step: DownloadStep, share: Float, color: Color) {
        val was = this.step
        val from = this.share
        val isNew = step != was || share != goal
        this.mark = mark
        this.step = step
        this.color = color
        goal = share
        invalidateDraw()
        if (!isNew) return
        job?.cancel()
        settle()
        val isStill = coroutineScope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        if (isReused || isStill) return
        when {
            step == DownloadStep.DONE && was != DownloadStep.NONE -> tick()
            step == DownloadStep.RUNS -> fill(if (was == DownloadStep.RUNS) from else 0f)
        }
    }

    private fun settle() {
        share = goal
        risen = 1f
        fresh = 0f
    }

    private fun fill(from: Float) {
        share = from
        move { spent ->
            share = from + (goal - from) * doneOf(spent, FILL_MS)
            spent < FILL_MS
        }
    }

    private fun tick() {
        risen = 0f
        fresh = 1f
        move(
            then = {
                delay(TICK_STAYS_MS)
                goOn { spent ->
                    fresh = 1 - (spent / SWAP_MS).coerceAtMost(1f)
                    spent < SWAP_MS
                }
            },
        ) { spent ->
            risen = doneOf(spent, TICK_MS)
            spent < TICK_MS
        }
    }

    private fun move(then: suspend () -> Unit = {}, step: (spent: Float) -> Boolean) {
        job = coroutineScope.launch {
            goOn(step)
            then()
        }
    }

    private suspend fun goOn(step: (spent: Float) -> Boolean) {
        var spent = 0f
        eachFrame { millis ->
            spent += millis
            invalidateDraw()
            step(spent)
        }
    }

    override fun ContentDrawScope.draw() {
        isReused = false
        with(mark) {
            when (step) {
                DownloadStep.NONE -> none(color)
                DownloadStep.WAITS -> filled(0f, color)
                DownloadStep.RUNS -> filled(share, color)
                DownloadStep.DONE -> tick(risen, lerp(color, colors.accent, fresh))
            }
        }
    }

    override fun onReset() {
        isReused = true
    }

    override fun onDetach() = settle()
}

/** The first shape of this icon, or all but it, in a square of 24. */
internal fun ImageVector.shape(first: Boolean): Path {
    val nodes = root.nodes()
    val second = nodes.withIndex().filter { it.value is PathNode.MoveTo }.getOrNull(1)?.index ?: nodes.size
    return (if (first) nodes.take(second) else nodes.drop(second)).toPath()
}

private fun VectorGroup.nodes(): List<PathNode> = flatMap { node ->
    when (node) {
        is VectorPath -> node.pathData
        is VectorGroup -> node.nodes()
    }
}

/** Draws [shape], which is [side] wide, over the scope. */
internal fun DrawScope.shape(shape: Path, color: Color, alpha: Float = 1f, side: Float = 24f, down: Float = 0f) =
    scale(size.width / side, pivot = Offset.Zero) {
        translate(top = down) { drawPath(shape, color, alpha) }
    }

/** How long a new tick is in the accent. */
private const val TICK_STAYS_MS = 420L
