package neiro.tour

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.toSize
import kotlin.math.abs

/** The parts of the screen the feature tour points at. */
enum class TourTarget {
    LibraryViews,
    LibrarySubviews,
    LibrarySearch,
    LibraryFilters,
    TabBar,
    MoreTab,
    BrowseSearch,
    LanguageChips,
    PinnedDock,
    BrowseSource,
    GetSources,
    QuickChips,
    SoloChip,
    ChapterFilter,
}

/** Where a [FeatureTour] runs; each shows only its own steps. */
enum class TourScope(internal val inPlaceOrder: Boolean) {
    /** The home screen's tabs; steps play top to bottom. */
    Home(inPlaceOrder = true),

    /** The series page; steps play in the order they are declared. */
    Series(inPlaceOrder = false),
}

/** Where each tour target is drawn, in window coordinates, while it is fully on screen (not clipped by a parent). */
internal object TourTargets {
    val bounds = mutableStateMapOf<TourTarget, Rect>()

    // The element that last reported each target, so a leaving one (a list row animating out) doesn't drop the entry
    // of the one that took its place
    private val owners = HashMap<TourTarget, Any>()

    fun report(target: TourTarget, owner: Any, rect: Rect?) {
        if (rect == null) {
            if (owners[target] === owner) {
                owners.remove(target)
                bounds.remove(target)
            }
            return
        }
        owners[target] = owner
        if (bounds[target] != rect) bounds[target] = rect
    }
}

/** Reports this element's bounds as [target] for the feature tour. */
fun Modifier.tourTarget(target: TourTarget): Modifier = this then TourTargetElement(target)

private data class TourTargetElement(val target: TourTarget) : ModifierNodeElement<TourTargetNode>() {
    override fun create() = TourTargetNode(target)
    override fun update(node: TourTargetNode) {
        if (node.target != target) TourTargets.report(node.target, node, null)
        node.target = target
    }
}

private class TourTargetNode(var target: TourTarget) : Modifier.Node(), GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val whole = Rect(coordinates.positionInWindow(), coordinates.size.toSize())
        val shown = coordinates.boundsInWindow()
        val fullyShown = !whole.isEmpty &&
            abs(shown.width - whole.width) < 1f && abs(shown.height - whole.height) < 1f
        TourTargets.report(target, this, whole.takeIf { fullyShown })
    }

    override fun onDetach() {
        TourTargets.report(target, this, null)
    }
}
