package neiro.tour

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement

/** The parts of the screen the feature tour points at. */
enum class TourTarget {
    LibrarySearch,
    CategoryChips,
    TabBar,
    MoreTab,
    BrowseSearch,
    LanguageChips,
    PinnedDock,
    BrowseSource,
    GetSources,
}

/** Where each tour target is drawn, in window coordinates, while it is on screen. */
internal object TourTargets {
    val bounds = mutableStateMapOf<TourTarget, Rect>()
}

/** Reports this element's bounds as [target] for the feature tour. */
fun Modifier.tourTarget(target: TourTarget): Modifier = this then TourTargetElement(target)

private data class TourTargetElement(val target: TourTarget) : ModifierNodeElement<TourTargetNode>() {
    override fun create() = TourTargetNode(target)
    override fun update(node: TourTargetNode) {
        if (node.target != target) TourTargets.bounds.remove(node.target)
        node.target = target
    }
}

private class TourTargetNode(var target: TourTarget) : Modifier.Node(), GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val rect = coordinates.boundsInWindow()
        if (TourTargets.bounds[target] != rect) TourTargets.bounds[target] = rect
    }

    override fun onDetach() {
        TourTargets.bounds.remove(target)
    }
}
