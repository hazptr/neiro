package neiro.track

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.core.navigation.BrowseSourceRoute
import mihon.core.navigation.LocalNavigator
import neiro.library.LibraryGrid
import neiro.library.edgeToEdge
import neiro.library.middle
import neiro.library.withTrays
import neiro.look.LookEasing
import neiro.tray.Tray
import neiro.tray.TrayRows
import neiro.tray.TrayState
import neiro.tray.opening
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock

/**
 * Asks about tracking a series that was added by holding its cover in a source's list, in a tray under that cover.
 * [state] is the list's or the grid's, [series] what it shows.
 */
@Stable
class AskInList internal constructor(
    private val state: ScrollableState,
    private val series: LazyPagingItems<StateFlow<Manga>>,
    private val ask: AskTracking,
    private val auto: AutoTracking,
    private val scope: CoroutineScope,
    private val guess: () -> Int,
) {
    val list: LazyListState get() = state as LazyListState
    val grid: LazyGridState get() = state as LazyGridState

    val touches = Touches()

    private val trays =
        TrayState<AskOffer>(TrayState.Moves(PageTracking.OPEN_MS, PageTracking.CLOSE_MS, LookEasing))

    /** The list has an item for more series before them, the grid only while they load. */
    private val rows = TrayRows.of(state) {
        if (state is LazyListState || series.loadState.prepend is LoadState.Loading) 1 else 0
    }

    /** Of the open tray, 0 before it is laid out: under a row at the screen's foot it isn't until that goes up. */
    private var height = 0

    internal val open: AskOffer? get() = trays.trays.firstOrNull { it.id == trays.openId }?.content

    /** Asks about each series added, as long as this is collected. [isFree]: nothing lies over the list. */
    internal suspend fun follow(isFree: () -> Boolean): Unit = auto.added.collectLatest { id ->
        val touched = touches.count
        val found = ask.find(id) ?: return@collectLatest
        val offer = ask.offer(id, found, AskedBy.ADDING) ?: return@collectLatest
        // What is under a finger, or was scrolled, stays where it is
        if (touches.isDown || touches.count != touched || !isFree()) return@collectLatest
        val at = (0 until series.itemCount).indexOfFirst { series.peek(it)?.value?.id == id }
        if (at < 0) return@collectLatest
        height = 0
        touches.moves {
            trays.open(at.toLong(), offer, rows, places(), { height.takeIf { it > 0 } ?: guess() })
        }
    }

    private fun places() = (0L until series.itemCount).toList()

    internal fun close() {
        scope.launch { touches.moves { trays.close(rows, places()) } }
    }

    /** Takes it away with the series it was among. */
    internal fun clear() = trays.clear()

    private fun open(count: Int): List<Pair<Tray<AskOffer>, Int>> =
        trays.trays.filter { it.id < count }.sortedBy { it.id }.map { it to it.id.toInt() }

    /** In place of the grid's own; a series is known by its place, as there. */
    fun items(grid: LazyGridScope, count: Int, content: @Composable (Int) -> Unit) =
        withTrays(count, trays.span, open(count), { from, until ->
            grid.items(until - from, key = { (from + it).toLong() }) { content(from + it) }
        }) { tray, at ->
            grid.item(key = tray.key, span = { GridItemSpan(maxLineSpan) }) {
                val shape = LibraryGrid(PADDING, CommonMangaItemDefaults.GridHorizontalSpacer, 0.dp, 0.dp)
                Panel(tray, { shape.middle(at % trays.span, trays.span, it, this) }, Modifier.edgeToEdge(PADDING))
            }
        }

    /** As for the grid. */
    fun items(list: LazyListScope, count: Int, content: @Composable (Int) -> Unit) =
        withTrays(count, span = 1, open(count), { from, until ->
            list.items(until - from, key = { (from + it).toLong() }) { content(from + it) }
        }) { tray, _ ->
            list.item(key = tray.key) { Panel(tray, { LIST_MIDDLE.toPx() }, Modifier) }
        }

    @Composable
    private fun Panel(tray: Tray<AskOffer>, cover: Density.(Float) -> Float, modifier: Modifier) {
        val offer = tray.content
        val width = remember(tray) { floatArrayOf(0f) }
        AskPanel(
            offer = offer,
            tracker = ask::tracker,
            cover = { cover(width[0]) },
            actions = AskActions(
                onTrack = {
                    offer.track(ask)
                    close()
                },
                onSkip = {
                    offer.skip(ask)
                    close()
                },
                onChoose = {
                    ask.choose(it)
                    close()
                },
                onSeen = { ask.seen(offer.manga, offer.by, Clock.System.now()) },
            ),
            modifier = modifier
                .opening(null, 0.dp, { height = it }) { tray.share }
                .onSizeChanged { width[0] = it.width.toFloat() },
        )
    }

    private companion object {
        /** Of the grids round their covers. */
        val PADDING = 8.dp

        /** Where the middle of a row's cover is: 16 from the side, 40 wide. */
        val LIST_MIDDLE = 36.dp
    }
}

/** About how high a tray is with a few trackers. */
private val TALL = 268.dp

@Composable
fun rememberAskInGrid(series: LazyPagingItems<StateFlow<Manga>>): AskInList =
    rememberAsk(rememberLazyGridState(), series)

@Composable
fun rememberAskInList(series: LazyPagingItems<StateFlow<Manga>>): AskInList =
    rememberAsk(rememberLazyListState(), series)

@Composable
private fun rememberAsk(state: ScrollableState, series: LazyPagingItems<StateFlow<Manga>>): AskInList {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navigator = LocalNavigator.current
    val window = LocalWindowInfo.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val guess by rememberUpdatedState(with(LocalDensity.current) { (TALL * fontScale).roundToPx() })
    val ask = remember(state, series) {
        AskInList(state, series, graph.askTracking, graph.autoTracking, scope) { guess }
    }
    LaunchedEffect(ask, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ask.follow { window.isWindowFocused && navigator.current is BrowseSourceRoute }
        }
    }
    val isStartingOver = series.loadState.refresh is LoadState.Loading
    LaunchedEffect(isStartingOver) { if (isStartingOver) ask.clear() }
    ask.open?.let { AskSearch(it, onTracked = ask::close) }
    return ask
}
