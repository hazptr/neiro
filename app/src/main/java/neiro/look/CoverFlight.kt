package neiro.look

import android.app.Application
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.requireView
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import coil3.SingletonImageLoader
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import mihon.core.navigation.TrackInfoDialogRoute
import neiro.home.HomeGraph
import neiro.home.HomePreferences
import neiro.home.rememberIsBeside
import neiro.preview.Banner
import neiro.preview.shownBanner
import neiro.story.COVER_TOP
import neiro.story.SeriesModels
import neiro.story.StoryView
import neiro.story.clockHeight
import neiro.story.landing
import neiro.story.seriesStart
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** A cover on its way between its place in a list and the top of its series page: the picture that was tapped itself. */
internal class CoverFlight(private val source: CoverNode, private val isOpening: Boolean) {
    private val layer: GraphicsLayer = source.requireGraphicsContext().createGraphicsLayer()
    private val context = source.requireGraphicsContext()

    /** The one in the list, which isn't drawn meanwhile. */
    private var inList: CoverNode? = source.takeIf { isOpening }
    private val mangaId = source.mangaId
    private val size = source.place()?.size ?: Size.Zero
    private var alpha by mutableFloatStateOf(1f)
    private var isLanded = false
    var isOver = false
        private set

    fun takeOff() {
        isLanded = false
        alpha = 1f
        redraw()
    }

    /** Null when there is no such cover any more: then the one it left stays. */
    fun goesTo(cover: CoverNode?) {
        inList = cover
        if (cover != null) {
            cover.invalidateDraw()
        } else if (!isOpening) {
            end()
        }
    }

    /** The real one is under it, and it goes. */
    suspend fun land() {
        if (isOver) return
        isLanded = true
        redraw()
        var last = 0L
        while (alpha > 0f && !SeriesOpening.setting.isStill) {
            withFrameNanos { now ->
                if (last != 0L) alpha = (alpha - (now - last) / 1e6f / LAND_MS).coerceAtLeast(0f)
                last = now
            }
        }
        end()
    }

    fun end() {
        if (isOver) return
        isOver = true
        isLanded = true
        SeriesOpening.move?.let { if (it.flight === this) it.flight = null }
        redraw()
        context.releaseGraphicsLayer(layer)
    }

    private fun redraw() {
        for (cover in listOfNotNull(inList, headerOf(mangaId))) if (cover.isAttached) cover.invalidateDraw()
    }

    /** Whether [cover] is the one in the air, or where that goes. */
    fun hides(cover: CoverNode): Boolean =
        !isLanded && (cover === inList || (cover.isHeader && cover.mangaId == mangaId))

    /** Takes the picture along from where it was drawn last. */
    fun ContentDrawScope.take(cover: CoverNode) {
        if (cover !== source) return
        layer.record { this@take.drawContent() }
    }

    /**
     * Also before the cover has been taken along, which may come later in the same frame: a picture that is on no screen
     * for a frame is thrown away.
     */
    fun DrawScope.draw(origin: Offset) {
        val move = SeriesOpening.move ?: return
        val size = this@CoverFlight.size
        if (isOver || size.isEmpty()) return
        val to = SeriesOpening.landing(move)
        val now = lerp(move.from ?: to, to, SeriesOpening.p).translate(-origin)
        // Both ends may have another shape: it is cut anew on its way, not stretched
        val by = maxOf(now.width / size.width, now.height / size.height)
        layer.alpha = alpha
        translate(now.center.x - size.width * by / 2, now.center.y - size.height * by / 2) {
            val (x, y) = Offset((size.width * by - now.width) / 2, (size.height * by - now.height) / 2)
            clipRect(x, y, x + now.width, y + now.height) {
                scale(by, by, Offset.Zero) { drawLayer(layer) }
            }
        }
    }

    companion object {
        private const val LAND_MS = 100

        /** All covers there are, whatever screen they are on. */
        val covers = mutableSetOf<CoverNode>()

        /** The one of [mangaId] on screen, whole or nearly, that is nearest to [at]. */
        fun coverOf(mangaId: Long, at: Offset): CoverNode? = covers
            .filter { it.mangaId == mangaId && !it.isHeader && it.isSeen() }
            .minByOrNull { cover -> cover.place()?.let { distance(it, at) } ?: Float.MAX_VALUE }

        /** The one a finger at [at] is on. */
        fun coverAt(at: Offset): CoverNode? =
            covers.firstOrNull { !it.isHeader && it.place()?.contains(at) == true && it.isSeen() }

        fun headerOf(mangaId: Long): CoverNode? =
            covers.firstOrNull { it.isHeader && it.mangaId == mangaId && it.place() != null }

        private fun distance(rect: Rect, at: Offset): Float {
            val nearest = Offset(at.x.coerceIn(rect.left, rect.right), at.y.coerceIn(rect.top, rect.bottom))
            return (at - nearest).getDistanceSquared()
        }
    }
}

/** Off where a cover is of the series that is open. */
internal val LocalCoversFly = compositionLocalOf { true }

/** A cover its series page opens from, if [data] is one. */
internal fun Modifier.coverFlies(data: Any?): Modifier = when (data) {
    is MangaCover -> then(CoverElement(data.mangaId, data, isHeader = false))
    is Manga -> then(CoverElement(data.id, data, isHeader = false))
    else -> this
}

/** The cover on the page of [mangaId], where those land. */
internal fun Modifier.coverLands(mangaId: Long): Modifier = then(CoverElement(mangaId, null, isHeader = true))

private data class CoverElement(val mangaId: Long, val data: Any?, val isHeader: Boolean) :
    ModifierNodeElement<CoverNode>() {
    override fun create() = CoverNode(mangaId, data, isHeader)

    override fun update(node: CoverNode) {
        node.mangaId = mangaId
        node.data = data
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "coverFlies"
    }
}

internal class CoverNode(var mangaId: Long, var data: Any?, val isHeader: Boolean) :
    Modifier.Node(),
    DrawModifierNode,
    LayoutAwareModifierNode,
    CompositionLocalConsumerModifierNode {
    // They stay good while it scrolls
    private var coordinates: LayoutCoordinates? = null

    override fun onAttach() {
        CoverFlight.covers += this
    }

    override fun onDetach() {
        CoverFlight.covers -= this
        coordinates = null
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    override fun ContentDrawScope.draw() {
        val flight = SeriesOpening.move?.flight
        if (flight == null || !flight.hides(this@CoverNode)) return drawContent()
        with(flight) { take(this@CoverNode) }
    }

    /** In root pixels. */
    fun place(): Rect? = coordinates?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) }

    /** Whether nearly all of it is on the screen its series would open over. */
    fun isSeen(): Boolean {
        val whole = place()?.takeUnless { it.isEmpty } ?: return false
        val seen = coordinates?.boundsInRoot() ?: return false
        return seen.height >= whole.height * 0.6f && seen.width >= whole.width * 0.6f &&
            currentValueOf(LocalCoversFly) && SeriesOpening.isIn(requireView())
    }

    /** Whether its picture has been loaded, in any size. */
    fun isLoaded(): Boolean {
        val context = currentValueOf(LocalContext)
        val loader = SingletonImageLoader.get(context)
        val key = loader.components.key(data ?: return false, Options(context)) ?: return false
        return loader.memoryCache?.keys?.any { it.key == key } == true
    }
}

/** Tells the opening about the series page's header while it's there. */
@Composable
internal fun CoverLands(mangaId: Long, header: StoryView) {
    DisposableEffect(mangaId, header) {
        SeriesOpening.page(mangaId, header)
        onDispose { SeriesOpening.leavePage(header) }
    }
}

/** Over all screens: tells the opening what they are, and draws the cover in the air. */
@Composable
fun CoverFlightHost(navigator: Navigator) {
    val context = LocalContext.current
    val atEnd by HomePreferences.instance.seriesAtEnd.collectAsState()
    val setting = OpeningSetting(
        part = appLook.opening(),
        isStill = rememberStill(),
        landing = landing(seriesStart(atEnd && hasColumns())),
        landingBeside = landing(wholeWindow().width - Widths.series(wholeWindow().width)),
        isBeside = rememberIsBeside(),
        hasBanner = ::hasBanner,
        bannerFoot = with(LocalDensity.current) { (clockHeight() + COVER_TOP + appLook.headerPicture).toPx() },
        hasColumns = hasColumns(),
        color = lookColors.mid,
        view = LocalView.current,
        models = remember { SeriesModels.of(context) },
    )
    val scope = rememberCoroutineScope()
    val front = (navigator.routes.lastOrNull { it !is TrackInfoDialogRoute } as? MangaRoute)?.mangaId
    val routes = navigator.routes.toList()
    SideEffect {
        SeriesOpening.setting = setting
        SeriesOpening.scope = scope
        SeriesOpening.follow(routes, front)
    }
    DisposableEffect(setting.view) { onDispose { SeriesOpening.forget(setting.view) } }
    val gestures = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher?.transitionState
    LaunchedEffect(gestures, navigator) { gestures?.collect { SeriesOpening.gesture(it, navigator) } }

    var origin by remember { mutableStateOf(Offset.Zero) }
    Spacer(
        Modifier.fillMaxSize().onPlaced { origin = it.positionInRoot() }.drawBehind {
            SeriesOpening.move?.flight?.run { draw(origin) }
        },
    )
}

private suspend fun hasBanner(mangaId: Long): Boolean {
    val getManga = withContext(Dispatchers.IO) { Injekt.get<Application>().metroGraph<HomeGraph>().getManga }
    val manga = getManga.await(mangaId) ?: return false
    // Not off the main thread: what the page is composed with has to be there before it
    return Banner.isThere(manga.source, manga.shownBanner)
}

/** Where a series' cover is in the window, on a page that starts at [start]. */
@Composable
internal fun landing(start: Dp): Rect {
    val margin = appLook.margin
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val width = LocalWindowInfo.current.containerSize.width
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    return with(LocalDensity.current) { landing(start + margin, statusBar, width, isLtr) }
}
