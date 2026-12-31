package neiro.look

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.toSize
import coil3.SingletonImageLoader
import coil3.request.Options
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover

/** Off where a cover is of the series that is open. */
internal val LocalCoversFly = compositionLocalOf { true }

/** A cover its series page opens from, if [data] is one. */
internal fun Modifier.coverFlies(data: Any?): Modifier = when (data) {
    is MangaCover -> then(CoverElement(data.mangaId, data))
    is Manga -> then(CoverElement(data.id, data))
    else -> this
}

private data class CoverElement(val mangaId: Long, val data: Any) : ModifierNodeElement<CoverNode>() {
    override fun create() = CoverNode(mangaId, data)

    override fun update(node: CoverNode) {
        node.mangaId = mangaId
        node.data = data
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "coverFlies"
    }
}

internal class CoverNode(var mangaId: Long, var data: Any) :
    Modifier.Node(),
    DrawModifierNode,
    LayoutAwareModifierNode,
    CompositionLocalConsumerModifierNode {
    // They stay good while it scrolls
    private var coordinates: LayoutCoordinates? = null

    /** Who draws it elsewhere meanwhile, and gets what would be drawn here. */
    var drawnBy: (ContentDrawScope.() -> Unit)? = null
        set(value) {
            field = value
            if (isAttached) invalidateDraw()
        }

    override fun onAttach() {
        all += this
    }

    override fun onDetach() {
        all -= this
        coordinates = null
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    override fun ContentDrawScope.draw() {
        val other = drawnBy ?: return drawContent()
        other()
    }

    /** In root pixels. */
    fun place(): Rect? = coordinates?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) }

    /** Whether nearly all of it is on the screen. */
    fun isSeen(): Boolean {
        val whole = place()?.takeUnless { it.isEmpty } ?: return false
        val seen = coordinates?.boundsInRoot() ?: return false
        return seen.height >= whole.height * 0.6f && seen.width >= whole.width * 0.6f && currentValueOf(LocalCoversFly)
    }

    /** Whether its picture has been loaded, in any size. */
    fun isLoaded(): Boolean {
        val context = currentValueOf(LocalContext)
        val loader = SingletonImageLoader.get(context)
        val key = loader.components.key(data, Options(context)) ?: return false
        return loader.memoryCache?.keys?.any { it.key == key } == true
    }

    companion object {
        /** All covers there are, whatever screen they are on. */
        val all = mutableSetOf<CoverNode>()
    }
}
