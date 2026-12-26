package neiro.look

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import mihon.core.navigation.TrackInfoDialogRoute
import mihon.presentation.core.util.isTabletUi
import neiro.story.StoryView
import neiro.story.landing
import tachiyomi.domain.manga.model.MangaCover
import kotlin.math.roundToInt

/** A cover on its way between its place in the library and the top of its series page. */
@Stable
internal class CoverFlight(val cover: MangaCover, val share: Float, from: Rect, to: Rect) {
    var from by mutableStateOf(from)
    var to by mutableStateOf(to)

    /** 0 in the library, 1 on the page. */
    val progress = Animatable(0f)
    var opening by mutableStateOf(true)

    /** Whether its picture is there; until then the one it leaves stays. */
    var drawn by mutableStateOf(false)
    var landed by mutableStateOf(false)
}

/** The covers that can fly, the page they fly to, and the one in the air. */
internal object CoverFlights {
    private class Origin(val cover: MangaCover, val share: Float, val place: LayoutCoordinates)

    private val origins = mutableMapOf<Any, Origin>()
    private var header: StoryView? by mutableStateOf(null)
    private var headerOf = 0L

    /** The series whose page is in front, from the moment it is asked for. */
    var inFront by mutableStateOf<Long?>(null)

    /** Whether the status bar's signs stand on a series' banner, which is dark in every theme. */
    val isClockOnBanner: Boolean
        get() = header?.takeIf { headerOf == inFront }?.isClockOnBanner == true

    /** The series whose page a cover opened, and how many screens there were then. */
    private var opened: Pair<Long, Int>? = null

    /** Where covers land before their page has said so; null while they can't fly. */
    var landing: Rect? = null

    var current by mutableStateOf<CoverFlight?>(null)
        private set

    fun place(token: Any, cover: MangaCover, share: Float, place: LayoutCoordinates) {
        origins[token] = Origin(cover, share, place)
    }

    fun remove(token: Any) {
        origins.remove(token)
    }

    fun page(mangaId: Long, state: StoryView) {
        header = state
        headerOf = mangaId
    }

    fun leavePage(state: StoryView) {
        if (header === state) header = null
    }

    /** The cover of [mangaId] that's on screen, whole or nearly. */
    private fun origin(mangaId: Long): Pair<Origin, Rect>? = origins.values.firstNotNullOfOrNull { origin ->
        if (origin.cover.mangaId != mangaId || !origin.place.isAttached) return@firstNotNullOfOrNull null
        val whole = Rect(origin.place.positionInRoot(), origin.place.size.toSize())
        val seen = origin.place.boundsInRoot()
        if (whole.isEmpty || seen.height < whole.height * 0.6f || seen.width < whole.width * 0.6f) {
            null
        } else {
            origin to whole
        }
    }

    fun opens(navigator: Navigator): Boolean {
        val route = navigator.current as? MangaRoute ?: return false
        return landing != null && origin(route.mangaId) != null
    }

    fun closes(navigator: Navigator): Boolean {
        val (id, depth) = opened ?: return false
        val page = header ?: return false
        return landing != null && headerOf == id && navigator.routes.size == depth - 1 && page.scrolled() == 0f
    }

    /** A gesture moves the page itself. */
    fun leftByGesture() {
        opened = null
    }

    suspend fun moved(navigator: Navigator) {
        if (opens(navigator)) {
            open((navigator.current as MangaRoute).mangaId, navigator.routes.size)
        } else if (closes(navigator)) {
            close()
        } else {
            current = null
        }
    }

    private suspend fun open(mangaId: Long, depth: Int) {
        val (origin, from) = origin(mangaId) ?: return
        val flight = CoverFlight(origin.cover, origin.share, from, landing ?: return)
        opened = mangaId to depth
        current = flight
        withTimeoutOrNull(DRAW_WAIT) { until { flight.drawn } }
        if (!flight.drawn) {
            // No cover, or not at hand: the page has its own
            current = null
            return
        }
        flight.progress.animateTo(1f, tween(OPEN_MS, easing = LookEasing)) {
            header?.takeIf { headerOf == mangaId }?.frame?.takeIf { it != Rect.Zero }?.let { flight.to = it }
        }
        withTimeoutOrNull(PAGE_WAIT) {
            until {
                headerOf == mangaId &&
                    header?.frame.let { it != null && it != Rect.Zero }
            }
        }
        flight.landed = true
        // The page's own is under it by now
        withTimeoutOrNull(HOLD) { until { (header?.scrolled() ?: 0f) > 0f } }
        current = null
    }

    private suspend fun close() {
        val (mangaId, _) = opened ?: return
        val page = header ?: return
        opened = null
        val flight = current ?: run {
            val cover = lastCover ?: return
            CoverFlight(cover.first, cover.second, page.frame, page.frame).also { it.progress.snapTo(1f) }
        }
        flight.to = page.frame
        flight.landed = false
        flight.opening = false
        current = flight
        withTimeoutOrNull(DRAW_WAIT) { until { flight.drawn } }
        if (!flight.drawn) {
            // No cover, or not at hand: the page has its own
            current = null
            return
        }
        // The library is there again after a frame or two; without the cover in it, there's nowhere to go
        val found = withTimeoutOrNull(DRAW_WAIT) { until { origin(mangaId) != null } }
        if (found != null) {
            flight.progress.animateTo(0f, tween(CLOSE_MS, easing = LookEasing)) {
                origin(mangaId)?.let { flight.from = it.second }
            }
        }
        flight.landed = true
        // The library's own fades in when it's new: this one stays on it until then
        if (found != null) {
            withTimeoutOrNull(HOLD * 2) {
                until {
                    origin(mangaId)?.let { flight.from = it.second }
                    false
                }
            }
        }
        current = null
    }

    /** What the last flight carried, for the way back. */
    private var lastCover: Pair<MangaCover, Float>? = null

    fun carried(flight: CoverFlight) {
        lastCover = flight.cover to flight.share
    }

    fun hidesOrigin(mangaId: Long): Boolean {
        val flight = current ?: return false
        return flight.cover.mangaId == mangaId && !flight.landed && (!flight.opening || flight.drawn)
    }

    fun hidesPage(mangaId: Long): Boolean {
        val flight = current ?: return false
        return flight.cover.mangaId == mangaId && !flight.landed && (flight.opening || flight.drawn)
    }

    private suspend fun until(done: () -> Boolean) {
        while (!done()) withFrameNanos { }
    }

    private const val OPEN_MS = 320
    private const val CLOSE_MS = 240
    private const val DRAW_WAIT = 120L
    private const val PAGE_WAIT = 400L
    private const val HOLD = 120L
}

/** A cover that flies to its series page, read as far as [share]. */
@Composable
internal fun Modifier.coverFlies(cover: MangaCover, share: Float): Modifier {
    val token = remember { Any() }
    DisposableEffect(token) { onDispose { CoverFlights.remove(token) } }
    // Its coordinates stay good while it scrolls, so it only says so when it's placed anew
    return onPlaced { CoverFlights.place(token, cover, share, it) }
        .drawWithContent { if (!CoverFlights.hidesOrigin(cover.mangaId)) drawContent() }
}

/** Tells the flights about the series page's header while it's there. */
@Composable
internal fun CoverLands(mangaId: Long, header: StoryView) {
    DisposableEffect(mangaId, header) {
        CoverFlights.page(mangaId, header)
        onDispose { CoverFlights.leavePage(header) }
    }
}

/** The screens' change under a flight, null for the app's own. */
fun flightTransition(navigator: Navigator, forward: Boolean): ContentTransform? = when {
    forward && CoverFlights.opens(navigator) -> fadeIn(tween(220, delayMillis = 80)) togetherWith fadeOut(tween(140))
    !forward && CoverFlights.closes(navigator) -> fadeIn(tween(180, delayMillis = 40)) togetherWith fadeOut(tween(120))
    else -> null
}

fun flightLeftByGesture() = CoverFlights.leftByGesture()

/** Over all screens: the cover in the air. */
@Composable
fun CoverFlightHost(navigator: Navigator) {
    val density = LocalDensity.current
    val still = rememberStill()
    val tablet = isTabletUi() || windowWidth() >= Widths.BESIDE
    val window = LocalWindowInfo.current.containerSize
    val margin = appLook.margin
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val landing = with(density) { landing(margin, statusBar, window.width, isLtr) }.takeUnless { still || tablet }
    val inFront = (navigator.routes.lastOrNull { it !is TrackInfoDialogRoute } as? MangaRoute)?.mangaId
    SideEffect {
        CoverFlights.landing = landing
        CoverFlights.inFront = inFront
    }
    LaunchedEffect(navigator.current, navigator.routes.size) { CoverFlights.moved(navigator) }

    val flight = CoverFlights.current ?: return
    SideEffect { CoverFlights.carried(flight) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        key(flight) { FlyingCover(flight) { origin } }
    }
}

@Composable
private fun FlyingCover(flight: CoverFlight, origin: () -> Offset) {
    val context = LocalContext.current
    val size = remember(flight) { flight.to.size }
    // The page shows through as it lands
    val alpha by animateFloatAsState(if (flight.landed && flight.opening) 0f else 1f, tween(120), label = "landed")
    // At the library's size first, which is in memory, then at the page's over it
    val small = remember(flight) {
        ImageRequest.Builder(context)
            .data(flight.cover)
            .size(flight.from.width.roundToInt(), flight.from.height.roundToInt())
            .listener(onSuccess = { _, _ -> flight.drawn = true })
            .build()
    }
    val large = remember(flight) {
        ImageRequest.Builder(context)
            .data(flight.cover)
            .size(size.width.roundToInt(), size.height.roundToInt())
            .build()
    }
    Box(
        Modifier
            // Both ends may have another shape: it is cut anew on its way, not stretched
            .layout { measurable, constraints ->
                val now = lerp(flight.from, flight.to, flight.progress.value)
                val shown = measurable.measure(Constraints.fixed(now.width.roundToInt(), now.height.roundToInt()))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    shown.place((now.left - origin().x).roundToInt(), (now.top - origin().y).roundToInt())
                }
            }
            .graphicsLayer { this.alpha = alpha }
            .clip(RectangleShape),
    ) {
        AsyncImage(small, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        AsyncImage(large, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
