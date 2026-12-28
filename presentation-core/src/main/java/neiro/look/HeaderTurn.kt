package neiro.look

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import neiro.look.LookMotion.Companion.SWAP_MS

// While something is picked a page has another header. It is seen better and better over the one it stands in for, and
// less and less when it goes; both are pictures of what was drawn, so neither page nor header is laid out for it.

private val LocalHeaderTurn = staticCompositionLocalOf<HeaderTurn?> { null }

/** Material's, in which one header turns into another where both have [turns]. */
@Composable
internal fun TurningScaffold(
    modifier: Modifier,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    snackbarHost: @Composable () -> Unit,
    floatingActionButton: @Composable () -> Unit,
    floatingActionButtonPosition: FabPosition,
    containerColor: Color,
    contentColor: Color,
    contentWindowInsets: WindowInsets,
    content: @Composable (PaddingValues) -> Unit,
) {
    val turn = remember { HeaderTurn() }
    CompositionLocalProvider(LocalHeaderTurn provides turn) {
        Scaffold(
            modifier = modifier then LeavingElement(turn),
            topBar = topBar,
            bottomBar = bottomBar,
            snackbarHost = snackbarHost,
            floatingActionButton = floatingActionButton,
            floatingActionButtonPosition = floatingActionButtonPosition,
            containerColor = containerColor,
            contentColor = contentColor,
            contentWindowInsets = contentWindowInsets,
            content = content,
        )
    }
}

/** The column of Mihon's own header, another one [whilePicking]. */
@Composable
fun HeaderColumn(modifier: Modifier, whilePicking: Boolean, content: @Composable ColumnScope.() -> Unit) =
    key(whilePicking) { Column(modifier.turns(whilePicking), content = content) }

/** Goes on a header, whose place another one takes [whilePicking]. */
@Composable
fun Modifier.turns(whilePicking: Boolean): Modifier {
    val turn = LocalHeaderTurn.current ?: return this
    return this then HeaderElement(turn, whilePicking)
}

/** The two headers of a page. */
private class HeaderTurn {
    /** What the page has by itself, as it was last drawn. */
    var plain: Picture? = null
        set(value) {
            val old = field
            field = value
            if (old !== value) old?.releaseUnused()
        }

    /** Draws the header that goes, off the page. */
    var leaving: LeavingNode? = null

    fun releaseUnless(picture: Picture) {
        if (picture !== plain && picture !== leaving?.picture) picture.release()
    }
}

/** What [node] drew, and where; without one it isn't there any more. */
private class Picture(private val context: GraphicsContext, var node: HeaderNode?) {
    val layer: GraphicsLayer = context.createGraphicsLayer()

    /** Where it is, or was last, from the window's corner. */
    var at = Offset.Zero
        get() = node?.place() ?: field

    fun DrawScope.draw(from: Offset, seen: Float) {
        layer.alpha = seen
        val off = at - from
        translate(off.x, off.y) { drawLayer(layer) }
    }

    fun releaseUnused() {
        if (node == null) release()
    }

    fun release() = context.releaseGraphicsLayer(layer)
}

private data class HeaderElement(private val turn: HeaderTurn, private val whilePicking: Boolean) :
    ModifierNodeElement<HeaderNode>() {
    override fun create() = HeaderNode(turn, whilePicking)

    // The one is never made into the other
    override fun update(node: HeaderNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "turns"
        properties["whilePicking"] = whilePicking
    }
}

private class HeaderNode(private val turn: HeaderTurn, private val whilePicking: Boolean) :
    Modifier.Node(),
    DrawModifierNode {
    private var picture: Picture? = null
    private var seen = NOT_DRAWN

    override fun ContentDrawScope.draw() {
        val picture = picture ?: Picture(requireGraphicsContext(), this@HeaderNode).also { picture = it }
        picture.layer.record { this@draw.drawContent() }
        val here = place() ?: Offset.Zero
        if (whilePicking) {
            if (seen == NOT_DRAWN) begin()
            if (seen < 1f) turn.plain?.run { draw(here, 1f) }
            picture.run { draw(here, seen) }
        } else {
            turn.plain = picture
            picture.run { draw(here, 1f) }
        }
    }

    fun place(): Offset? = if (isAttached) {
        requireLayoutCoordinates().takeIf { it.isAttached }?.positionInRoot()
    } else {
        null
    }

    private fun begin() {
        val isStill = coroutineScope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        // From where the one before had got to
        val from = turn.leaving?.left() ?: 0f
        turn.leaving?.stop()
        seen = if (isStill || turn.plain == null) 1f else from
        if (seen == 1f) return
        coroutineScope.launch {
            eachFrame { millis ->
                seen = (seen + millis / SWAP_MS).coerceAtMost(1f)
                invalidateDraw()
                seen < 1f
            }
        }
    }

    override fun onDetach() {
        val picture = picture ?: return
        this.picture = null
        picture.at = place() ?: picture.at
        picture.node = null
        val shown = seen
        seen = NOT_DRAWN
        if (whilePicking && shown > 0f) turn.leaving?.start(picture, shown)
        turn.releaseUnless(picture)
    }

    private companion object {
        const val NOT_DRAWN = -1f
    }
}

private data class LeavingElement(private val turn: HeaderTurn) : ModifierNodeElement<LeavingNode>() {
    override fun create() = LeavingNode(turn)

    override fun update(node: LeavingNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "leavingHeader"
    }
}

/** Over the page, so the header fades off whatever comes, and whenever it does. */
private class LeavingNode(private val turn: HeaderTurn) : Modifier.Node(), DrawModifierNode {
    var picture: Picture? = null
        private set
    private var seen = 0f
    private var job: Job? = null

    override fun onAttach() {
        turn.leaving = this
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val picture = picture ?: return
        picture.run { draw(requireLayoutCoordinates().positionInRoot(), seen) }
    }

    fun start(picture: Picture, from: Float) {
        stop()
        if (coroutineScope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return
        this.picture = picture
        seen = from
        invalidateDraw()
        job = coroutineScope.launch {
            eachFrame { millis ->
                seen -= millis / SWAP_MS
                invalidateDraw()
                seen > 0f
            }
            job = null
            stop()
        }
    }

    /** How much of it is still seen. */
    fun left(): Float = if (picture == null) 0f else seen.coerceAtLeast(0f)

    fun stop() {
        val picture = picture ?: return
        job?.cancel()
        this.picture = null
        picture.release()
    }

    override fun onDetach() {
        stop()
        turn.leaving = null
        turn.plain = null
    }
}
