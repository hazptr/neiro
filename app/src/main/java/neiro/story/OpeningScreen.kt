package neiro.story

import android.os.SystemClock
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope

/** Draws each screen as far as a series' page is out of the list, and knows where it was touched last. */
@Composable
fun rememberOpeningNavEntryDecorator(): NavEntryDecorator<NavKey> = remember {
    NavEntryDecorator { entry ->
        val key = remember(entry.contentKey) { entry.contentKey.toString() }
        val isLeaving = LocalNavAnimatedContentScope.current.transition.targetState == EnterExitState.PostExit
        val picture = remember { ScreenPicture() }
        val leaves = { SeriesOpening.move?.let { it.isLeaving && it.page.isAt(key) } == true }
        val comesTwice = {
            SeriesOpening.setting.part.hasPageTwice &&
                SeriesOpening.move?.let { it.isMoving && !it.isBeside && it.page.isAt(key) } == true
        }
        val isList = { SeriesOpening.move?.let { it.isMoving && !it.isBeside && it.list.isAt(key) } == true }
        Box(
            modifier = Modifier
                .then(OpeningElement(key, isLeaving, picture))
                // Drawn from its picture, a page on its way back isn't here for touches
                .graphicsLayer {
                    clip = leaves()
                    if (clip) shape = Nowhere
                }
                .drawWithContent {
                    picture.isTaken = picture.layer != null && (leaves() || isList())
                    val layer = picture.layer?.takeIf { picture.isTaken || comesTwice() }
                    if (layer == null) return@drawWithContent drawContent()
                    layer.record { this@drawWithContent.drawContent() }
                },
            propagateMinConstraints = true,
        ) {
            entry.Content()
        }
    }
}

/** A screen as it was drawn last, for as long as it moves: one that is gone before it is over is drawn from it. */
internal class ScreenPicture {
    var layer: GraphicsLayer? = null
    var isTaken = false
}

private object Nowhere : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect.Zero)
}

/** Whether the entry with this [key] shows this route: its key starts with it, whatever number follows. */
private fun NavKey.isAt(key: String): Boolean = key.startsWith(toString())

private data class OpeningElement(
    private val key: String,
    private val isLeaving: Boolean,
    private val picture: ScreenPicture,
) : ModifierNodeElement<OpeningScreen>() {
    override fun create() = OpeningScreen(key, isLeaving, picture)

    override fun update(node: OpeningScreen) {
        node.key = key
        node.isLeaving = isLeaving
        node.picture = picture
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "opening"
    }
}

/** One screen of the back stack. */
internal class OpeningScreen(var key: String, var isLeaving: Boolean, var picture: ScreenPicture) :
    Modifier.Node(),
    DrawModifierNode,
    LayoutAwareModifierNode,
    PointerInputModifierNode {
    private var coordinates: LayoutCoordinates? = null

    /** The finger that is on its second tap of two. */
    private var dropped: Long? = null

    /** Where the finger came down, until it moves. */
    private var pressed: Offset? = null

    var isDrawn = false
        private set

    fun shows(route: NavKey): Boolean = route.isAt(key)

    override fun onAttach() {
        picture.layer = requireGraphicsContext().createGraphicsLayer()
        SeriesOpening.screens += this
    }

    override fun onDetach() {
        SeriesOpening.screens -= this
        val context = requireGraphicsContext()
        picture.layer?.let { if (!SeriesOpening.left(this, it, context)) context.releaseGraphicsLayer(it) }
        picture.layer = null
        coordinates = null
        isDrawn = false
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    override fun ContentDrawScope.draw() {
        isDrawn = true
        val move = SeriesOpening.move ?: return drawContent()
        val isPage = shows(move.page)
        val isMoving = move.isMoving
        when {
            // One that another series was opened over
            !isPage && !shows(move.list) -> return

            !isPage && move.isBeside -> drawContent()

            !isMoving -> if (isPage != move.isLeaving) drawContent()

            else -> {
                val origin = coordinates?.positionInRoot() ?: Offset.Zero
                val places = SeriesOpening.places(move, origin)
                val p = SeriesOpening.p
                val gone = SeriesOpening.gone(move)?.layer
                val layer = picture.layer ?: return drawContent()
                // One drawn from its picture brings that up to date and shows nothing itself
                val part = SeriesOpening.setting.part
                val isPicture = !isPage || move.isLeaving || part.hasPageTwice
                if (isPicture) drawContent()
                with(part) {
                    // Drawn twice as it is, it lacks in one place whatever is clipped away in the other
                    (if (isPage) gone else layer)?.compositingStrategy = strategy(hasListTwice)
                    (if (isPage) layer else gone)?.compositingStrategy = strategy(hasPageTwice)
                    if (!isPage) {
                        list(p, places) { drawLayer(layer) }
                        if (gone != null) page(p, places) { drawLayer(gone) }
                    } else {
                        if (gone != null) list(p, places) { drawLayer(gone) }
                        page(p, places) { if (isPicture) drawLayer(layer) else this@draw.drawContent() }
                    }
                }
            }
        }
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        val change = pointerEvent.changes.first()
        if (change.changedToDownIgnoreConsumed()) {
            val at = coordinates?.localToRoot(change.position) ?: return
            val last = SeriesOpening.touch
            val now = SystemClock.uptimeMillis()
            // It would hit whatever has just come under the finger
            val isSecond = last != null && SeriesOpening.move?.page?.let(::shows) == true &&
                now - last.time < DOUBLE_MS && (at - last.at).getDistance() < with(requireDensity()) { 24.dp.toPx() }
            dropped = change.id.value.takeIf { isSecond }
            if (!isSecond) {
                SeriesOpening.touch = Touch(at, now)
                CoverFlight.coverAt(at)?.let { SeriesOpening.setting.models.pressed(it.mangaId) }
                pressed = change.position
            }
        }
        pressed?.let {
            if ((change.position - it).getDistance() < requireDensity().run { SLOP.toPx() }) return@let
            pressed = null
            SeriesOpening.setting.models.drop()
        }
        if (dropped != null) {
            pointerEvent.changes.forEach { it.consume() }
            if (pointerEvent.changes.none { it.pressed }) dropped = null
        }
    }

    override fun onCancelPointerInput() {
        dropped = null
    }

    private companion object {
        const val DOUBLE_MS = 300
        val SLOP = 8.dp

        fun strategy(isTwice: Boolean) = if (isTwice) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
}
