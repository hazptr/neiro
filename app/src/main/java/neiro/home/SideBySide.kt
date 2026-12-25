package neiro.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceAtMost
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import neiro.discover.TryNextSeries
import neiro.look.Widths
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.preview.Banner
import neiro.ui.keepOwnSwipes
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Home in a window of [Widths.WIDE] and on, under its words: every series in [reading] with its picture, name and own
 * Continue in one row, then what else is new and what to try next, each once both are known. [height] is the window's,
 * clear of the bar at its foot.
 */
@Composable
internal fun SideBySide(
    reading: List<HomeSeries>,
    alsoNew: List<NewSeries>?,
    tryNext: List<TryNextSeries>?,
    height: Dp,
    top: Dp,
    scroll: ScrollState,
    tray: TryNextTray,
    actions: HomeActions,
    tryNextActions: TryNextActions,
) = BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
    val width = maxWidth
    val look = appLook
    val series = remember(reading) { reading.map(RowSizes::withPageThatFits) }
    val shapes = remember(series) { series.map { RowSizes.shape(it, Banner.isThere(it.cover.sourceId, it.banner)) } }
    val room = width - look.margin * 2
    val high = RowSizes.height(shapes, height, width, room, look.gap)
    val widths = shapes.map { RowSizes.width(it, high, room) }
    Column {
        when (series.size) {
            0 -> Unit
            1 -> Alone(series.single(), widths.single(), high, actions)
            else -> SeriesRow(series, widths, high, width, scroll, actions)
        }
        if (alsoNew == null || tryNext == null) return@Column
        val hasColumns = width >= Widths.COLUMNS
        if (hasColumns && alsoNew.isNotEmpty() && tryNext.isNotEmpty()) {
            val beside = Widths.alsoNew(width)
            Row {
                Column(Modifier.width(beside)) { AlsoNew(alsoNew, columns = 1, actions.readNew, actions.openNew) }
                Column(Modifier.weight(1f)) { TryNextWall(tryNext, width - beside, tray, tryNextActions) }
            }
            return@Column
        }
        if (alsoNew.isNotEmpty()) AlsoNew(alsoNew, columns = 2, actions.readNew, actions.openNew)
        if (tryNext.isEmpty()) return@Column
        val over = RowSizes.over(high.takeIf { series.isNotEmpty() }, alsoNew.size, LocalDensity.current.fontScale)
        if (hasColumns || series.isEmpty() || height - top - over >= TRY_NEXT_TWO_ROWS) {
            TryNextWall(tryNext, width, tray, tryNextActions)
        } else {
            TryNextRow(tryNext, tray, tryNextActions)
        }
    }
}

@Composable
private fun SeriesRow(
    series: List<HomeSeries>,
    widths: List<Dp>,
    high: Dp,
    width: Dp,
    scroll: ScrollState,
    actions: HomeActions,
) {
    val look = appLook
    val density = LocalDensity.current
    val inSight by remember(widths, width, density) {
        derivedStateOf {
            RowSizes.inSight(widths, look.gap, with(density) { scroll.value.toDp() } - look.margin, width)
        }
    }
    SideEffect { PageImages.keep(inSight.count()) }
    DisposableEffect(Unit) { onDispose { PageImages.keep(0) } }
    val first = series.indexOfFirst { !it.isUpToDate }
    val nameLines = nameLines(series, widths)
    var buttonHeight by remember { mutableIntStateOf(0) }
    Box(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
        if (first >= 0) Spacer(Modifier.matchParentSize().then(look.rowLine { buttonHeight }))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .keepOwnSwipes()
                .horizontalScroll(scroll)
                .padding(horizontal = look.margin),
            horizontalArrangement = Arrangement.spacedBy(look.gap),
        ) {
            series.forEachIndexed { index, item ->
                key(item.mangaId) {
                    val frame = remember { PictureFrame() }
                    Column(Modifier.width(widths[index]).semantics { isTraversalGroup = true }) {
                        RowPicture(
                            series = item,
                            frame = frame,
                            actions = actions,
                            isLoaded = index in inSight,
                            isFaded = item.isUpToDate && first >= 0,
                            modifier = Modifier.size(widths[index], high),
                        )
                        Column(Modifier.nameClick(item, actions).padding(top = 10.dp, bottom = 10.dp)) {
                            Text(
                                text = item.title,
                                style = look.fitted(look.rowTitle, item.title),
                                minLines = nameLines,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            ChapterLine(item, MaterialTheme.typography.bodySmall)
                        }
                        if (!item.isUpToDate) {
                            RowButton(
                                item,
                                frame,
                                widths[index],
                                isFirst = index == first,
                                actions,
                                Modifier.onSizeChanged { buttonHeight = it.height },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The only one, larger, with its name and Continue beside its picture. */
@Composable
private fun Alone(series: HomeSeries, width: Dp, high: Dp, actions: HomeActions) {
    val look = appLook
    val frame = remember(series.mangaId) { PictureFrame() }
    var buttonHeight by remember { mutableIntStateOf(0) }
    Box(Modifier.padding(top = 8.dp, bottom = 8.dp)) {
        if (!series.isUpToDate) Spacer(Modifier.matchParentSize().then(look.rowLine { buttonHeight }))
        Row(Modifier.padding(horizontal = look.margin), Arrangement.spacedBy(20.dp)) {
            RowPicture(
                series = series,
                frame = frame,
                actions = actions,
                isLoaded = true,
                isFaded = false,
                modifier = Modifier.size(width, high),
            )
            Column(
                Modifier.weight(1f).align(Alignment.Bottom).semantics { isTraversalGroup = true },
            ) {
                NameAndChapter(series, Modifier.nameClick(series, actions).padding(vertical = 10.dp))
                if (!series.isUpToDate) {
                    RowButton(
                        series,
                        frame,
                        BUTTON_ALONE,
                        isFirst = true,
                        actions,
                        Modifier.widthIn(max = BUTTON_ALONE).onSizeChanged { buttonHeight = it.height },
                    )
                }
            }
        }
    }
}

@Composable
private fun RowPicture(
    series: HomeSeries,
    frame: PictureFrame,
    actions: HomeActions,
    isLoaded: Boolean,
    isFaded: Boolean,
    modifier: Modifier,
) {
    val state = stateOf(series)
    Box(
        modifier
            .framing(frame)
            .alpha(if (isFaded) CAUGHT_UP else 1f)
            .clip(lookCoverShape(or = MaterialTheme.shapes.small))
            .semantics { if (state != null) stateDescription = state },
    ) {
        TouchPicture(series, frame, actions, Modifier.fillMaxSize()) {
            if (isLoaded) {
                SeriesPicture(series, Modifier.fillMaxSize(), named = true)
            } else {
                Spacer(Modifier.fillMaxSize().background(lookColors.ink.copy(alpha = 0.08f)))
            }
        }
        NewCount(series)
    }
}

/** Continue of [series], in the colour of its cover for the [isFirst] one. */
@Composable
private fun RowButton(
    series: HomeSeries,
    frame: PictureFrame,
    width: Dp,
    isFirst: Boolean,
    actions: HomeActions,
    modifier: Modifier,
) {
    val look = appLook
    val colors = lookColors
    val own = if (isFirst) {
        movingCoverColors(series.cover)
    } else {
        CoverColors(lerp(colors.bg, colors.ink, 0.13f), colors.ink, isLoaded = true)
    }
    val numbered = width >= look.rowNumberFrom * LocalDensity.current.fontScale
    val button = continueButton(series, own, numbered) {
        actions.read(series, series.page?.file?.let(PageImages::get), frame.rect)
    }
    look.rowButton(button, modifier)
}

@Composable
private fun Modifier.nameClick(series: HomeSeries, actions: HomeActions): Modifier = fillMaxWidth().clickable(
    onClickLabel = stringResource(MR.strings.action_show_manga),
    role = Role.Button,
) { actions.openSeries(series) }

/** How many lines the longest name takes, two at most: all have as many, so the buttons stand in one line. */
@Composable
private fun nameLines(series: List<HomeSeries>, widths: List<Dp>): Int {
    val look = appLook
    val measurer = rememberTextMeasurer(cacheSize = HomeChoice.ROW_MAX)
    val density = LocalDensity.current
    val styles = series.map { key(it.mangaId) { look.fitted(look.rowTitle, it.title) } }
    return remember(series, widths, styles, density) {
        val isLong = series.indices.any {
            val room = Constraints(maxWidth = with(density) { widths[it].roundToPx() })
            measurer.measure(series[it].title, styles[it], constraints = room, maxLines = 2).lineCount > 1
        }
        if (isLong) 2 else 1
    }
}

/** How large the pictures side by side are: as high as each other, each in its own shape. */
internal object RowSizes {
    const val COVER = 2 / 3f
    const val BANNER = 1.5f

    /** [series] without a page that is a slice across the screen, which its cover or banner says more than. */
    fun withPageThatFits(series: HomeSeries): HomeSeries {
        val fits = series.pageShape != null && series.pageShape <= 1f
        return if (fits) series else series.copy(page = series.page?.copy(file = null))
    }

    /** The width by the height of what [SeriesPicture] shows of [series]; no narrower than a cover, for its button. */
    fun shape(series: HomeSeries, hasBanner: Boolean): Float = when {
        series.page?.file != null -> series.pageShape?.coerceAtLeast(COVER) ?: COVER
        hasBanner -> BANNER
        else -> COVER
    }

    fun width(shape: Float, high: Dp, room: Dp): Dp = (high * shape).coerceAtMost(room * 0.6f)

    /** In a [window] high, [width] wide with [room] for the row. Too few to fill it grow until they do. */
    fun height(shapes: List<Float>, window: Dp, width: Dp, room: Dp, gap: Dp): Dp {
        val usual = min(window * 0.42f, width * 0.6f).coerceIn(LEAST, 480.dp)
        val most = min(window * 0.56f, usual * 1.66f).coerceAtLeast(usual)
        val only = shapes.singleOrNull()
        if (only != null) return min(most, room * 0.5f / only).coerceAtLeast(LEAST)
        val taken = shapes.fold(0.dp) { sum, shape -> sum + width(shape, usual, room) }
        if (taken == 0.dp) return usual
        return (usual * ((room - gap * (shapes.size - 1)) / taken)).coerceIn(usual, most)
    }

    /**
     * Which of the pictures so [widths] wide load: those at least partly between [from], in the row, and [width]
     * further, and one more at either side.
     */
    fun inSight(widths: List<Dp>, gap: Dp, from: Dp, width: Dp): IntRange {
        var start = 0.dp
        var first = -1
        var last = -1
        widths.forEachIndexed { index, wide ->
            if (start + wide > from && start < from + width) {
                if (first < 0) first = index
                last = index
            }
            start += wide + gap
        }
        if (first < 0) return IntRange.EMPTY
        return (first - 1).coerceAtLeast(0)..(last + 1).coerceAtMost(widths.lastIndex)
    }

    /** About what stands over Try next in a window without columns: pictures [high], if any, and [alsoNew] series. */
    fun over(high: Dp?, alsoNew: Int, fontScale: Float): Dp =
        HEADER + (if (high == null) 0.dp else high + 16.dp + 120.dp * fontScale) +
            (if (alsoNew == 0) 0.dp else 52.dp + 74.dp * ((alsoNew + 1) / 2))

    private val LEAST = 180.dp
}

private val BUTTON_ALONE = 340.dp
