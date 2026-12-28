package neiro.home

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.tachiyomi.ui.home.HomeRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.discover.TryNextSeries
import neiro.discover.TryNextSeries.Reason
import neiro.live.SeriesPlace
import neiro.look.LookEasing
import neiro.look.LookMotion
import neiro.look.appLook
import neiro.look.lookMotion
import neiro.look.uncovered
import neiro.track.AskActions
import neiro.track.AskOffer
import neiro.track.AskPanel
import neiro.track.AskSearch
import neiro.track.AskTracking
import neiro.track.AskedBy
import neiro.track.AutoTrackingGraph
import neiro.track.PageTracking
import neiro.track.Touches
import neiro.tray.CoverTaps
import neiro.tray.TrayActions
import neiro.tray.TrayDetails
import neiro.tray.TrayPanel
import neiro.tray.TraySeries
import neiro.tray.TraySizes
import neiro.tray.TrayViewModel
import neiro.tray.opening
import neiro.tray.rememberTraySizes
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.source.local.isLocal
import kotlin.math.roundToInt
import kotlin.time.Clock

/** The series of Try next that lies open under the row, at most one, and the way there. */
@Stable
internal class TryNextTray(
    private val model: TrayViewModel,
    private val scope: CoroutineScope,
    private val scroll: ScrollState,
    private val context: Context,
    var motion: LookMotion,
    private val openPage: (TryNextSeries) -> Unit,
) {
    /** What is drawn, also while it closes. */
    sealed interface Shown {
        val series: TryNextSeries
    }

    /** The series itself. Without [known] its room only is there. */
    class Opened(
        override val series: TryNextSeries,
        val place: SeriesPlace,
        val details: TrayDetails?,
        val known: TraySeries?,
    ) : Shown

    /** Whether it is to be tracked, once it was added. */
    class Asked(override val series: TryNextSeries, val offer: AskOffer) : Shown

    /** One being added: it stays in the row, at [index], as long as that is asked about. */
    private class Held(val series: TryNextSeries, val index: Int)

    private var held: Held? by mutableStateOf(null)
    private var listed: List<TryNextSeries> = emptyList()

    val touches = Touches()

    var shown: Shown? by mutableStateOf(null)
        private set

    var openId: Long? by mutableStateOf(null)
        private set

    /** A tap goes to the series page instead ([HomePreferences.libraryCoverToPage]). */
    var toPage by mutableStateOf(false)

    val share = Animatable(0f)
    val taps = CoverTaps()

    /** The page's content, which goes along as it scrolls. */
    var page: LayoutCoordinates? = null

    /** Of the page's content, not scrolled, in pixels: where the row of covers ends, and where the tray does. */
    var rowFoot by mutableIntStateOf(0)
    var foot by mutableIntStateOf(0)

    /** How much the tray takes of the page, from the first frame on; what is after it is drawn over that until it is open. */
    var room = 0f
    val unopened: Float get() = room * (1 - share.value)

    /** The width of the tray's picture and how much of the page the bar covers, in pixels. */
    var pictureWidth = 0
    var bar = 0

    private var move: Job? = null

    /** Its place in the row. */
    var index = 0
        private set

    /** Where [part] ends in the page's content. */
    fun footOf(part: LayoutCoordinates): Int {
        val top = page?.takeIf { it.isAttached }?.localPositionOf(part)?.y ?: 0f
        return top.roundToInt() + part.size.height
    }

    /** [row] with the open one where and what it was. */
    fun listed(row: List<TryNextSeries>): List<TryNextSeries> {
        val waits = held?.let { row.keeping(it.series, it.index) } ?: row
        val open = shown?.series?.takeIf { it.mangaId == openId }
        listed = open?.let { waits.keeping(it, index) } ?: waits
        if (open != null) index = listed.indexOfFirst { it.mangaId == open.mangaId }
        return listed
    }

    /** [actions], with a series that is being added staying where it is. */
    fun holding(actions: TryNextActions) = TryNextActions(
        open = actions.open,
        add = { suggestion ->
            val at = listed.indexOfFirst { it.mangaId == suggestion.best.id }
            held = listed.getOrNull(at)?.let { Held(it, at) }
            actions.add(suggestion)
        },
        notForMe = {
            held = null
            actions.notForMe(it)
        },
        hide = actions.hide,
    )

    /** Asks about the series [mangaId], which was added here. [isFree]: nothing lies over the page. */
    suspend fun added(mangaId: Long, ask: AskTracking, isFree: () -> Boolean) {
        val series = held?.series?.takeIf { it.mangaId == mangaId } ?: return
        val touched = touches.count
        try {
            val offer = ask.find(mangaId)?.let { ask.offer(mangaId, it, AskedBy.ADDING) } ?: return
            if (touches.isDown || touches.count != touched || !isFree()) return
            if (openId == null) index = held?.index ?: return
            ask(series, offer)
        } finally {
            held = null
        }
    }

    private suspend fun ask(series: TryNextSeries, offer: AskOffer) = touches.moves {
        move?.cancelAndJoin()
        // What is open about the series itself makes way
        share.animateTo(0f, tween(PageTracking.CLOSE_MS, easing = LookEasing))
        model.stop()
        index = listed.indexOfFirst { it.mangaId == series.mangaId }
        openId = series.mangaId
        foot = 0
        move = scope.launch { grow(Asked(series, offer), tween(PageTracking.OPEN_MS, easing = LookEasing)) }
        move?.join()
    }

    /** Closes it when its series left the [row] for another reason than being added. */
    suspend fun check(row: List<TryNextSeries>) {
        val open = (shown as? Opened)?.series?.takeIf { it.mangaId == openId } ?: return
        if (row.any { it.mangaId == open.mangaId }) return
        val isAdded = open.reason is Reason.Like && model.series(open.mangaId).first().manga.favorite
        if (!isAdded) close()
    }

    fun tap(series: TryNextSeries) {
        if (toPage) return openPage(series)
        when (taps.tap(series.mangaId, SystemClock.uptimeMillis(), openId)) {
            CoverTaps.Tap.Twice -> twice(series)
            CoverTaps.Tap.Closed -> close()
            CoverTaps.Tap.Opened -> open(series)
        }
    }

    /** A second quick tap on the one that lies open. */
    fun twice() {
        shown?.let { twice(it.series) }
    }

    private fun twice(series: TryNextSeries) = model.twice(context, series.mangaId) { openPage(series) }

    fun openPage() {
        shown?.let { openPage(it.series) }
    }

    /** Has [series] open as it was. */
    fun restore(series: TryNextSeries) {
        openId = series.mangaId
        shown = follow(series, known = null)
        move = scope.launch { share.snapTo(1f) }
    }

    private fun follow(series: TryNextSeries, known: TraySeries?): Opened {
        val place = model.show(series.mangaId, pictureWidth)
        val details = (series.reason as? Reason.Like)?.let { model.details(it.suggestion.best) }
        return Opened(series, place, details, known)
    }

    private fun open(series: TryNextSeries) {
        openId = series.mangaId
        move?.cancel()
        move = scope.launch {
            // A few frames; what is open stays until then
            val known = model.series(series.mangaId).first()
            val next = follow(series, known)
            val _ = snapshotFlow { next.place.stand }.first { it != null }
            grow(next, motion.unfold(isOpening = true))
        }
    }

    private suspend fun grow(next: Shown, way: FiniteAnimationSpec<Float>) = coroutineScope {
        shown = next
        if (next is Asked) room = 0f else withFrameNanos {}
        launch { share.animateTo(1f, way) }
        // Once its room is there
        repeat(2) { withFrameNanos {} }
        val foot = snapshotFlow { foot }.first { it > 0 }
        val lift = foot - (scroll.viewportSize - bar)
        taps.lifted = lift > scroll.value
        if (taps.lifted) scroll.animateScrollTo(lift, way)
    }

    /** What there is to say of [shown], as it changes. */
    fun follow(shown: Opened) = model.series(shown.series.mangaId)

    fun download(series: TraySeries, action: DownloadAction) = model.download(series.manga, action)

    fun close() {
        if (openId == null) return
        openId = null
        taps.lifted = false
        model.stop()
        move?.cancel()
        move = scope.launch {
            val way = motion.unfold<Float>(isOpening = false)
            // Its room goes at the end, so the page is at its new foot by then
            val rest = (scroll.maxValue - (foot - rowFoot)).coerceAtLeast(0)
            if (scroll.value > rest) {
                launch { scroll.animateScrollTo(rest, way) }
            }
            share.animateTo(0f, way)
            shown = null
            room = 0f
            foot = 0
        }
    }
}

/** With [open] at [index] when it was a suggestion and, added since, isn't: it would go to another place, or nowhere. */
internal fun List<TryNextSeries>.keeping(open: TryNextSeries, index: Int): List<TryNextSeries> {
    val now = find { it.mangaId == open.mangaId }
    if (now != null && (now.reason is Reason.Like) == (open.reason is Reason.Like)) return this
    return (this - listOfNotNull(now).toSet()).toMutableList().apply { add(index.coerceIn(0, size), open) }
}

/** The tray under [row], as it was left; [bar] is how much of the page the tab bar covers. */
@Composable
internal fun rememberTryNextTray(
    row: List<TryNextSeries>,
    scroll: ScrollState,
    bar: Dp,
    onOpenPage: (TryNextSeries) -> Unit,
): TryNextTray {
    // The library has one of its own
    val model = metroViewModel<TrayViewModel>(key = "tryNext")
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sizes = rememberTraySizes()
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    val openPage by rememberUpdatedState(onOpenPage)
    val toPage by HomePreferences.instance.libraryCoverToPage.collectAsState()
    val context = LocalContext.current
    val motion = lookMotion
    val tray = remember(model, scroll, context) {
        TryNextTray(model, scope, scroll, context, motion) { openPage(it) }.apply {
            pictureWidth = with(density) { sizes.picture.roundToPx() }
            this.toPage = toPage
            if (!toPage) row.find { it.mangaId == openId }?.let(::restore)
        }
    }
    SideEffect {
        openId = tray.openId.takeIf { tray.shown is TryNextTray.Opened }
        tray.toPage = toPage
        tray.motion = motion
        with(density) {
            tray.pictureWidth = sizes.picture.roundToPx()
            tray.bar = bar.roundToPx()
        }
    }
    DisposableEffect(model) { onDispose { model.stop() } }
    LaunchedEffect(row, tray.shown) { tray.check(row) }
    LaunchedEffect(toPage) { if (toPage) tray.close() }
    val isHere = isCurrentTab(HomeRoute)
    val asked = tray.shown as? TryNextTray.Asked
    // One that asks came by itself and doesn't hold anyone
    BackHandler(enabled = tray.openId != null && asked == null && isHere) { tray.close() }
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val window = LocalWindowInfo.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (isHere) {
        LaunchedEffect(tray, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                graph.autoTracking.added.collectLatest { id ->
                    tray.added(id, graph.askTracking) { window.isWindowFocused }
                }
            }
        }
    }
    asked?.let { AskSearch(it.offer, onTracked = tray::close) }
    return tray
}

/**
 * [tray] under a row of covers; [cover] is the middle of the open one, from the row's start. [saysWhy]: it says why the
 * series is there, which the row doesn't.
 */
@Composable
internal fun TryNextTrayPanel(
    tray: TryNextTray,
    cover: Density.() -> Float,
    actions: TryNextActions,
    saysWhy: Boolean = false,
) {
    val shown = when (val shown = tray.shown ?: return) {
        is TryNextTray.Asked -> return key(shown) { AskTray(tray, shown.offer, cover) }
        is TryNextTray.Opened -> shown
    }
    val known by remember(shown) { tray.follow(shown) }.collectAsStateWithLifecycle(shown.known)
    val sizes = rememberTraySizes()
    val look = appLook
    // How many chapters wait stands there already
    val hasReason = saysWhy && shown.series.reason !is Reason.NotStarted
    val over = look.trayReach + 4.dp
    val height = sizes.of(known, isAskedFor = shown.details != null, hasReason) + GAP
    val room = with(LocalDensity.current) { (over + height).toPx() }
    SideEffect { tray.room = room }
    // The bar stays clear of it
    Box(
        Modifier
            .padding(top = over)
            .height(height)
            .onGloballyPositioned { tray.foot = tray.footOf(it) },
    ) {
        val series = known ?: return@Box
        key(shown) { Tray(tray, shown, series, sizes, cover, actions, hasReason) }
    }
}

/** The tray that asks, with all of its room there from the start. */
@Composable
private fun AskTray(tray: TryNextTray, offer: AskOffer, cover: Density.() -> Float) {
    val context = LocalContext.current
    val ask = remember { context.metroGraph<AutoTrackingGraph>() }.askTracking
    var height by remember { mutableIntStateOf(0) }
    val room = with(LocalDensity.current) { height.toDp() }
    Box(
        Modifier
            .padding(top = appLook.trayReach + 4.dp)
            .heightIn(min = room)
            .onGloballyPositioned { if (height > 0) tray.foot = tray.footOf(it) },
    ) {
        AskPanel(
            offer = offer,
            tracker = ask::tracker,
            cover = cover,
            actions = AskActions(
                onTrack = {
                    offer.track(ask)
                    tray.close()
                },
                onSkip = {
                    offer.skip(ask)
                    tray.close()
                },
                onChoose = {
                    ask.choose(it)
                    tray.close()
                },
                onSeen = { ask.seen(offer.manga, offer.by) },
            ),
            modifier = Modifier.opening(null, GAP, { height = it }) { tray.share.value },
        )
    }
}

@Composable
private fun Tray(
    tray: TryNextTray,
    shown: TryNextTray.Opened,
    series: TraySeries,
    sizes: TraySizes,
    cover: Density.() -> Float,
    actions: TryNextActions,
    hasReason: Boolean,
) {
    val suggestion = (shown.series.reason as? Reason.Like)?.suggestion?.takeUnless { series.manga.favorite }
    TrayPanel(
        series = series,
        place = shown.place,
        sizes = sizes,
        cover = cover,
        actions = TrayActions(
            onOpenSeries = tray::openPage,
            onDownload = if (series.manga.isLocal()) null else ({ tray.download(series, it) }),
            onAdd = suggestion?.let { { actions.add(it) } },
            onNotForMe = suggestion?.let { { actions.notForMe(it) } },
        ),
        modifier = Modifier.uncovered(GAP) { tray.share.value },
        details = shown.details,
        reason = if (hasReason) reasonText(shown.series.reason) else null,
        share = { tray.share.value },
    )
}

/** The middle of the cover of the series [id], at [index], from the row's start, in pixels; at the [margin] when out of sight. */
internal fun LazyListState.middleOf(id: Long, index: Int, margin: Float): Float = with(layoutInfo) {
    val item = visibleItemsInfo.find { it.key == id }
    val width = viewportEndOffset - viewportStartOffset
    when {
        item != null -> (item.offset - viewportStartOffset + item.size / 2f).coerceIn(margin, width - margin)
        index < firstVisibleItemIndex -> margin
        else -> width - margin
    }
}

private val GAP = 8.dp
