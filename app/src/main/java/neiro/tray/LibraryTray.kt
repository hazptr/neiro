package neiro.tray

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.tachiyomi.ui.library.LibraryItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neiro.live.SeriesPlace
import neiro.look.lookMotion
import neiro.look.uncovered
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.source.local.isLocal

/** The tray as the library's list sees it: a tap on a cover, and what to draw under the row. */
class LibraryTray(
    private val model: TrayViewModel,
    private val context: Context,
    private val scope: CoroutineScope,
    private val density: Density,
    private val sizes: TraySizes,
    private val above: () -> Int,
    private val onAbove: () -> Unit,
    private val onOpenSeries: (Long) -> Unit,
) {
    val span: Int get() = model.state.span

    /** Whether any is open, or still closing. */
    val isThere: Boolean get() = model.state.trays.isNotEmpty()

    /** The series whose tray is open. */
    val openId: Long? get() = model.state.openId
    val isMoving: Boolean get() = model.state.isMoving

    /** While trays move, how much there is after the list's end, in pixels: the height of an item [TrayState.END]. */
    val room: Int get() = model.state.room

    /** Goes on the list. */
    val inRoom: Modifier = model.state.inRoom

    /** The trays among [items], in their order, with the place of each one's series. */
    fun placed(items: List<LibraryItem>): List<Pair<Tray<SeriesPlace>, Int>> = model.state.trays
        .mapNotNull { open -> items.indexOfFirst { it.id == open.id }.takeIf { it >= 0 }?.let { open to it } }
        .sortedBy { it.second }

    /** The cover of [series] was tapped in the [rows] of [items], which are [gap] apart. */
    fun tap(series: LibraryManga, items: List<LibraryItem>, rows: TrayRows, gap: Dp) {
        val id = series.manga.id
        when (model.state.tap(id, SystemClock.uptimeMillis())) {
            CoverTaps.Tap.Twice -> twice(id)

            CoverTaps.Tap.Closed -> close(rows, items)

            CoverTaps.Tap.Opened -> with(density) {
                val place = model.show(id, sizes.picture.roundToPx())
                val height = sizes.of(known(series)).roundToPx() + gap.roundToPx()
                // The change is there for the very next frame
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    model.state.open(id, place, rows, items.map { it.id }, { height }, above(), onAbove)
                }
            }
        }
    }

    /**
     * Keeps to how many series the [rows] have across. When that changes, as the phone is turned, the open one's row
     * is brought back into sight.
     */
    suspend fun followSpan(rows: TrayRows, items: () -> List<LibraryItem>) {
        snapshotFlow { rows.span }.collect { span ->
            if (span <= 0 || span == model.state.span) return@collect
            model.state.span = span
            val at = items().indexOfFirst { it.id == model.state.openId }
            if (at < 0) return@collect
            rows.put(at, 0)
            // As it is laid out there, it may have to go up for its tray to show
            val _ = withFrameNanos {}
            val row = rows.shown.firstOrNull { it.key == model.state.openId } ?: return@collect
            val height = with(density) { sizes.of(known(items()[at].libraryManga)).roundToPx() }
            val lift = TrayPlacing.lift(row.top, row.bottom, height, top = -above(), bottom = rows.bottom)
            if (lift == 0) return@collect
            onAbove()
            rows.put(at, lift - row.top)
        }
    }

    private fun twice(id: Long) = model.twice(context, id) { onOpenSeries(id) }

    /** Opens the reader where the series [id] goes on, without its tray; its page when there is nothing to read. */
    fun read(id: Long) = model.read(context, id) { onOpenSeries(id) }

    /** Takes it away at once. */
    fun clear() {
        model.stop()
        model.state.clear()
    }

    /** Takes it away when its series is no longer among [items], which it would be open over unseen. */
    fun keepTo(items: List<LibraryItem>) {
        val id = model.state.openId ?: return
        if (items.none { it.id == id }) clear()
    }

    fun close(rows: TrayRows, items: List<LibraryItem>) {
        if (model.state.openId == null) return
        model.stop()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { model.state.close(rows, items.map { it.id }) }
    }

    /** Has [onClose] close it on Back, and when series are selected, searched or filtered. */
    @Composable
    fun Closing(selecting: Boolean, query: String?, filtered: Boolean, onClose: () -> Unit) {
        val close = rememberUpdatedState(onClose)
        val shown = rememberUpdatedState(Triple(selecting, query, filtered))
        BackHandler(enabled = model.state.openId != null) { close.value() }
        LaunchedEffect(Unit) { snapshotFlow { shown.value }.drop(1).collect { close.value() } }
    }

    /**
     * The first time there is anything, the series read last is open, if its cover is in sight: once, by [isKnown], and
     * not where a tap [opensPage].
     */
    @Composable
    fun OpensFirst(
        rows: TrayRows,
        items: List<LibraryItem>,
        gap: Dp,
        isKnown: Preference<Boolean>,
        opensPage: Preference<Boolean>,
    ) {
        if (items.isEmpty()) return
        LaunchedEffect(Unit) {
            if (isKnown.get() || opensPage.get()) return@LaunchedEffect
            val _ = snapshotFlow { rows.span }.first { it > 0 }
            isKnown.set(true)
            val last = items.maxBy { it.libraryManga.lastRead?.toEpochMilliseconds() ?: 0L }.libraryManga
            if (last.lastRead == null || model.state.openId != null) return@LaunchedEffect
            if (rows.shown.any { it.key == last.manga.id && it.bottom <= rows.bottom }) tap(last, items, rows, gap)
        }
    }

    /** Goes on the list with the [rows]. */
    fun taps(rows: TrayRows): Modifier = Modifier.coverTaps(
        taps = model.state.taps,
        isOnCover = { y ->
            rows.shown.firstOrNull { it.key == model.state.openId }?.let { y - rows.inset < it.bottom } == true
        },
        onTwice = { model.state.openId?.let(::twice) },
    )

    private fun known(series: LibraryManga, language: String = "") = TraySeries(
        manga = series.manga,
        read = series.readCount.toInt(),
        total = series.totalChapters.toInt(),
        lastRead = series.lastRead?.toEpochMilliseconds()?.takeIf { it > 0 },
        language = language,
        isPaged = model.isPaged(series.manga),
    )

    /**
     * [tray], [gap] under the row of [item], whose cover's middle is at [cover] in a list of that width. It is uncovered
     * from the row on by [Tray.share].
     */
    @Composable
    fun Content(
        tray: Tray<SeriesPlace>,
        item: LibraryItem,
        cover: Density.(Float) -> Float,
        gap: Dp,
        modifier: Modifier,
    ) {
        val series = item.libraryManga
        val manga = series.manga
        val width = remember(tray) { floatArrayOf(0f) }
        val known = known(series, item.sourceLanguage)
        TrayPanel(
            series = known,
            place = tray.content,
            sizes = sizes,
            cover = { cover(width[0]) },
            actions = remember(manga) {
                TrayActions(
                    onOpenSeries = { onOpenSeries(manga.id) },
                    onDownload = if (manga.isLocal()) null else ({ model.download(manga, it) }),
                )
            },
            modifier = modifier
                .onSizeChanged {
                    width[0] = it.width.toFloat()
                    tray.height = it.height
                }
                .uncovered(gap) { tray.share },
            share = { tray.share },
        )
    }
}

/** [above] is how much there is over the list's top that [onAbove] takes away, for a row that needs the place. */
@Composable
fun rememberLibraryTray(above: () -> Int, onAbove: () -> Unit, onOpenSeries: (Long) -> Unit): LibraryTray {
    val model = metroViewModel<TrayViewModel>()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sizes = rememberTraySizes()
    val motion = lookMotion
    val open = rememberUpdatedState(onOpenSeries)
    // The app was closed with it open. The list comes back at its place, which counts the tray
    val _ = rememberSaveable(
        saver = Saver<TrayState<SeriesPlace>, LongArray>(
            save = { state -> state.openId?.let { longArrayOf(it, state.span.toLong()) } },
            restore = { (id, span) ->
                model.state.also {
                    if (it.openId == null) {
                        val place = model.show(id, with(density) { sizes.picture.roundToPx() })
                        it.restore(id, place, span.toInt())
                    }
                }
            },
        ),
    ) { model.state }
    return remember(model, context, scope, density, sizes, motion) {
        model.state.motion = motion
        LibraryTray(model, context, scope, density, sizes, above, onAbove) { open.value(it) }
    }
}
