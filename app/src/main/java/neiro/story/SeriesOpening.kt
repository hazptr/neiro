package neiro.story

import android.os.SystemClock
import android.view.View
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.util.lerp
import androidx.navigation3.runtime.NavKey
import androidx.navigationevent.NavigationEventTransitionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import neiro.look.CoverNode
import neiro.look.LookEasing
import neiro.look.OpeningPart
import neiro.look.OpeningPlaces
import kotlin.math.abs

/**
 * A series coming out of the list and going back into it: one share moves the page, the list and the cover between them.
 * Going back, a gesture and a change of mind only send it elsewhere.
 */
internal object SeriesOpening {

    /** 0 in the list, 1 on the page. Only read while drawing. */
    var p by mutableFloatStateOf(1f)
        private set

    /** What is under way, and as long after as the screen left is still there. */
    var move by mutableStateOf<Move?>(null)
        private set

    /** Of the window there is: it would keep one that is gone. */
    private var own: OpeningSetting? = null

    /** What the looks and the window say, before anything is drawn with it. */
    var setting: OpeningSetting
        get() = checkNotNull(own)
        set(value) {
            own = value
        }
    lateinit var scope: CoroutineScope

    /** The screens there are, by what they show. */
    val screens = mutableSetOf<OpeningScreen>()

    /** The last touch, in root pixels. */
    var touch: Touch? = null

    private var routes: List<NavKey>? = null

    /** From where series were opened, by how many screens there were then. */
    private val trips = mutableMapOf<Int, Trip>()
    private var running: Job? = null

    private var gesture: Gesture? = null

    private var header: StoryView? by mutableStateOf(null)
    private var headerOf by mutableLongStateOf(0L)

    /** The series whose page is in front, from the moment it is asked for. */
    private var inFront by mutableStateOf<Long?>(null)

    /** Whether the status bar's signs stand on a series' banner, which is dark in every theme. */
    val isClockOnBanner: Boolean by derivedStateOf {
        val moving = move?.takeIf { it.isMoving }
        val isUp = if (moving == null) headerOf == inFront else headerOf == moving.page.mangaId && p > SIGNS_FROM
        isUp && header?.isClockOnBanner == true
    }

    fun page(mangaId: Long, state: StoryView) {
        header = state
        headerOf = mangaId
    }

    fun leavePage(state: StoryView) {
        if (header === state) header = null
    }

    fun headerOf(mangaId: Long): StoryView? = header?.takeIf { headerOf == mangaId }

    /** For the page of [mangaId], once its series is known. */
    fun view(mangaId: Long, foldOpen: Boolean): StoryView = Snapshot.withoutReadObservation {
        val move = move?.takeIf { it.page.mangaId == mangaId }
        val isWaitedFor = move?.isMoving == false && !setting.isStill
        StoryView(foldOpen, arrival = Arrival(isIn = !isWaitedFor))
    }

    /** Goes by what changed on the back stack, before the screens do. */
    fun follow(now: List<NavKey>, front: Long?) {
        inFront = front
        val old = routes
        if (old == now) return
        routes = now.toList()
        val isByApp = gesture?.isOwn == false && move == null
        gesture = null
        if (old == null) return
        val opened = now.last() as? MangaRoute
        val closed = old.last() as? MangaRoute
        when {
            opened != null && now.size == old.size + 1 && now.subList(0, old.size) == old -> open(opened, old, now.size)

            closed != null && now.size < old.size && old.subList(0, now.size) == now && !isByApp ->
                close(closed, now.last(), old)

            else -> end()
        }
    }

    private fun open(page: MangaRoute, old: List<NavKey>, depth: Int) {
        val current = move
        if (current != null && current.page == page && current.list == old.last() && current.isMoving) {
            trips[depth] = Trip(page, current.tapped)
            go(current, 1f)
            return
        }
        end()
        val isBeside = setting.isBeside(old + page)
        // One after the other in there
        if (isBeside && old.size > 1) return
        val cover = touch?.takeIf { SystemClock.uptimeMillis() - it.time < TOUCH_MS }?.let {
            CoverFlight.coverOf(page.mangaId, it.at)?.takeIf(CoverNode::isLoaded)
        }
        trips[depth] = Trip(page, cover?.place())
        if (cover == null && setting.part.isPartly) return
        val next = Move(page, old.last(), isBeside, cover)
        if (!isDrawn(next.list)) {
            // A link that starts the app: there is nothing it could open from
            begin(next, 1f)
            next.isMoving = false
            return
        }
        next.flight = cover?.let { CoverFlight(it) }
        next.isBannerKnown = false
        scope.launch {
            val hasBanner = setting.hasBanner(page.mangaId)
            // Not on its way any more
            if (p == 0f) next.hasBanner = hasBanner
            next.isBannerKnown = true
        }
        begin(next, 0f)
        go(next, 1f)
    }

    private fun close(page: MangaRoute, list: NavKey, old: List<NavKey>) {
        val trip = trips.remove(old.size)?.takeIf { it.page == page && old[old.size - 2] == list }
        val current = move
        if (current?.page == page && current.list == list && current.isMoving) {
            go(current, 0f)
            return
        }
        end()
        if (setting.isBeside(old) || (trip?.from == null && setting.part.isPartly)) return
        val next = closing(page, list, trip)
        begin(next, 1f)
        go(next, 0f)
    }

    private fun closing(page: MangaRoute, list: NavKey, trip: Trip?): Move {
        val next = Move(page, list, isBeside = false, cover = null)
        next.tapped = trip?.from
        next.hasBanner = headerOf(page.mangaId)?.run { hasBanner && gone() == 0f } == true
        // Its cover isn't there to fly once it is scrolled: the list has its own
        if (trip?.from != null && headerOf(page.mangaId)?.scrolled() == 0f) {
            next.flight = CoverFlight.headerOf(page.mangaId)?.let { CoverFlight(it) }
        }
        return next
    }

    fun isDrawn(route: NavKey): Boolean = screens.any { it.shows(route) && it.isDrawn }

    private fun begin(next: Move, from: Float) {
        p = from
        move = next
    }

    /** On to [to] from wherever it is. */
    private fun go(move: Move, to: Float) {
        move.isLeaving = to == 0f
        move.isMoving = true
        move.flight?.takeOff()
        running?.cancel()
        running = scope.launch {
            if (!setting.isStill) {
                val from = p
                val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                val whole = maxOf(LEAST_MS, MOVE_MS * abs(to - from)) * scale
                var spent = 0f
                var first = 0L
                var last = 0L
                while (spent < whole) {
                    withFrameNanos { now ->
                        if (first == 0L) first = now
                        // Where it goes is there first: building it would hold it up on its way
                        if (last == 0L && !isThere(move, to) && now - first < WAIT_NS) return@withFrameNanos
                        spent += if (last == 0L) FRAME_MS else ((now - last) / 1e6f).coerceAtMost(SLOW_FRAME_MS)
                        last = now
                        move.look()
                        p = lerp(from, to, LookEasing.transform((spent / whole).coerceAtMost(1f)))
                    }
                }
            }
            land(move, to)
        }
    }

    /** Whether what [move] ends at is drawn; a page with its series, not only its place on the screen. */
    private fun isThere(move: Move, to: Float): Boolean = isDrawn(move.goal(to)) && move.isBannerKnown &&
        (to == 0f || headerOf(move.page.mangaId)?.frame?.let { it != Rect.Zero } == true)

    private suspend fun land(move: Move, to: Float) {
        p = to
        move.isMoving = false
        val flight = move.flight
        if (flight != null) {
            // It stands where the page's own comes in under it
            if (to == 1f) {
                withTimeoutOrNull(PAGE_WAIT) { until { headerOf(move.page.mangaId)?.arrival?.isIn == true } }
            }
            flight.land()
        }
        // The list goes on beside it; else what was left is drawn no more, and gone in a moment
        if (move.isBeside || screens.none { it.shows(move.goal(1 - to)) }) end()
    }

    /** How far the page is over the list on all of the screen, null while it stands. */
    fun overList(): Float? {
        val move = move ?: return null
        return if (move.isMoving && !move.isBeside && !setting.hasColumns) p else null
    }

    /** Where the cover is on the page now, in root pixels. */
    fun landing(move: Move): Rect {
        val page = headerOf(move.page.mangaId)
        val frame = page?.frame?.takeIf { it != Rect.Zero }
        if (frame != null) return frame.translate(0f, -page.scrolled())
        return if (move.isBeside) setting.landingBeside else setting.landing
    }

    /** What a look draws by, on a screen at [origin]. */
    fun places(move: Move, origin: Offset) = OpeningPlaces(
        from = (move.from ?: move.tapped.takeIf { setting.part.isPartly })?.translate(-origin),
        cover = landing(move).translate(-origin),
        bannerFoot = setting.bannerFoot - origin.y,
        hasBanner = move.hasBanner,
        hasColumns = setting.hasColumns,
        color = headerOf(move.page.mangaId)?.color?.takeIf { it.isSpecified } ?: setting.color,
    )

    /** Whether series open in the window of [view]. */
    fun isIn(view: View): Boolean = own?.view === view

    /**
     * With the window of [view]: the next one, which may be there already, starts anew, and still knows from where its
     * pages were opened.
     */
    fun forget(view: View) {
        end()
        routes = null
        if (isIn(view)) own = null
    }

    /** Everything is where it belongs. */
    fun end() {
        running?.cancel()
        running = null
        val last = move ?: return
        move = null
        p = 1f
        last.flight?.end()
        last.gone?.release()
    }

    /**
     * A screen is gone. One that still moves goes on as [picture], which isn't let go of until all is over: whether
     * that is so.
     */
    fun left(screen: OpeningScreen, picture: GraphicsLayer, context: GraphicsContext): Boolean {
        val last = move ?: return false
        val isPage = screen.shows(last.page)
        when {
            last.isBeside || (!isPage && !screen.shows(last.list)) -> return false

            last.isMoving && screen.picture.isTaken -> {
                last.gone?.release()
                last.gone = GoneScreen(picture, context, isPage)
                return true
            }

            last.isMoving -> end()

            isPage == last.isLeaving && last.flight?.isOver != false -> end()
        }
        return false
    }

    /** The screen of [move] that is only there as a picture. */
    fun gone(move: Move): GoneScreen? =
        move.gone?.takeIf { gone -> screens.none { it.isDrawn && it.shows(if (gone.isPage) move.page else move.list) } }

    /** Called with every step of a gesture back; [gesture] says when it ended. */
    fun gesture(state: NavigationEventTransitionState, navigator: Navigator) {
        val route = navigator.current
        val held = gesture
        if (state is NavigationEventTransitionState.InProgress) {
            if (route !is MangaRoute || !(held ?: begin(route, navigator)).let { it != null && it.isOwn }) return
            val moved = move?.takeIf { it.page == route } ?: return
            val left = 1 - state.latestEvent.progress
            moved.look()
            p = 1 - PEEK * (1 - left * left)
            return
        }
        // One that went back has popped the page by now, and it goes on from there
        if (held?.page != route) return
        gesture = null
        move?.takeIf { held.isOwn && it.page == route }?.let { go(it, 1f) }
    }

    /** Null as long as it isn't sure that the gesture is the page's. */
    private fun begin(page: MangaRoute, navigator: Navigator): Gesture? {
        if (screens.none { it.shows(page) && it.isLeaving }) return null
        if (!movesByGesture(navigator)) return Gesture(page, isOwn = false).also { gesture = it }
        if (setting.isStill) return null
        val list = navigator.previous ?: return null
        val current = move?.takeIf { it.page == page && it.list == list && it.isMoving }
        if (current != null) {
            running?.cancel()
        } else {
            end()
            val next = closing(page, list, trips[navigator.routes.size]?.takeIf { it.page == page })
            begin(next, 1f)
            next.flight?.takeOff()
        }
        return Gesture(page, isOwn = true).also { gesture = it }
    }

    /** Whether the look moves the page itself while a gesture goes back from it. */
    fun movesByGesture(navigator: Navigator): Boolean =
        navigator.current is MangaRoute && !setting.part.isPartly && !setting.isBeside(navigator.routes)

    suspend fun until(done: () -> Boolean) {
        while (!done()) withFrameNanos { }
    }

    private const val MOVE_MS = 170
    private const val LEAST_MS = 120f
    const val FRAME_MS = 16f

    /** What a held-up frame counts at most. */
    const val SLOW_FRAME_MS = 33f
    private const val PAGE_WAIT = 2000L
    private const val WAIT_NS = 500_000_000L
    private const val TOUCH_MS = 1500L

    /** How much of the way back a finger goes before it lets go. */
    private const val PEEK = 0.3f

    /** From where on the banner is under the status bar. */
    private const val SIGNS_FROM = 0.85f

    /** How long both screens are kept: held-up frames make the way longer, and taking one down while the page comes in too. */
    const val KEEP_MS = MOVE_MS + 430
}

/** A touch at [at], in root pixels. */
internal class Touch(val at: Offset, val time: Long)

/** A series opened from the cover at [from], null without one. */
private class Trip(val page: MangaRoute, val from: Rect?)

/** A gesture back from [page]; not [isOwn] where the app's own motion follows it. */
private class Gesture(val page: MangaRoute, val isOwn: Boolean)

/** What the screen shown and the look say about an opening. */
internal class OpeningSetting(
    val part: OpeningPart,
    /** With animations off everything is there at once. */
    val isStill: Boolean,
    /** Where the cover is on a page as wide as the window, and on one beside the list, before the page has said so. */
    val landing: Rect,
    val landingBeside: Rect,
    /** The foot of the picture behind that. */
    val bannerFoot: Float,
    /** Whether the page has its chapters beside the series. */
    val hasColumns: Boolean,
    /** A series' until its own is known. */
    val color: Color,
    /** Whether the last of some screens stands beside the first. */
    val isBeside: (List<NavKey>) -> Boolean,
    /** Whether a series has a picture to stand its cover on, by what the app has of it. */
    val hasBanner: suspend (Long) -> Boolean,
    val view: View,
    val models: SeriesModels,
)

/** The [layer] a screen, [isPage] or the list, was drawn to before it was gone. */
internal class GoneScreen(val layer: GraphicsLayer, private val context: GraphicsContext, val isPage: Boolean) {
    fun release() = context.releaseGraphicsLayer(layer)
}

/** One [page] on its way out of the [list] or back. */
@Stable
internal class Move(val page: MangaRoute, val list: NavKey, val isBeside: Boolean, private var cover: CoverNode?) {
    var isMoving by mutableStateOf(true)

    /** On the way back: touches are the list's then. */
    var isLeaving by mutableStateOf(false)
    var flight: CoverFlight? by mutableStateOf(null)
    var gone: GoneScreen? by mutableStateOf(null)

    /** Which cover of the series it goes back to. */
    var tapped: Rect? = cover?.place()

    /** Where the cover in the list is now. */
    var from: Rect? = tapped
        private set

    /** Whether the page has a banner, as far as it was known at the start: one that comes in later changes nothing. */
    var hasBanner = false
    var isBannerKnown = true

    /** The screen that is there alone at [p], 0 or 1. */
    fun goal(p: Float): NavKey = if (p == 1f) page else list

    /** Looks where the cover in the list is, which may have moved or gone. */
    fun look() {
        val near = tapped ?: return
        if (cover?.isAttached != true && SeriesOpening.isDrawn(list)) {
            cover = CoverFlight.coverOf(page.mangaId, near.center)
            flight?.goesTo(cover)
        }
        from = cover?.place() ?: from
    }
}

/** The screens' change while a series opens or closes, which draws both itself; null for the app's own. */
fun openingTransition(): ContentTransform? {
    if (SeriesOpening.move == null) return null
    return scaleIn(tween(SeriesOpening.KEEP_MS), UNSEEN) togetherWith scaleOut(tween(SeriesOpening.KEEP_MS), UNSEEN)
}

/** No screen shows it, but a change to nothing else would be over at once, and the screen left gone with it. */
private const val UNSEEN = 0.99999f

/**
 * Whether the look moves a series' page itself while a gesture goes back from it. As long as one opens, it does: the list
 * is still leaving, and the app's own motion would take it for the page and leave nothing to see.
 */
fun opensByGesture(navigator: Navigator): Boolean =
    SeriesOpening.move != null || SeriesOpening.movesByGesture(navigator)
