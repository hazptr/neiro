package neiro.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.formatChapterNumber
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.MoreVert
import neiro.chapters.rememberNearbyChapters
import neiro.look.MainButton
import neiro.look.NewBadge
import neiro.look.PictureEdge
import neiro.look.TabMark
import neiro.look.appLook
import neiro.look.lookColors
import neiro.setup.rememberGetSource
import neiro.story.notDownloadedButton
import neiro.ui.keepHorizontalSwipes
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Rect as ComposeRect

/** The picture with the series' name, Continue, Home's words and the covers of the others under it. */
@Composable
internal fun Hero(
    series: List<HomeSeries>,
    pager: PagerState,
    height: Dp,
    under: TryNextRoom?,
    top: Dp,
    actions: HomeActions,
    onPictureHeight: (Int) -> Unit,
) {
    val frame = remember { PictureFrame() }
    PictureAndRest(
        edge = PictureEdge.FOOT,
        height = height,
        under = under,
        top = top,
        picture = {
            val size = Modifier.fillMaxSize().onSizeChanged { onPictureHeight(it.height) }
            HeroPicture(series, pager, frame, actions, size)
        },
    ) {
        HeroText(series, pager, frame, actions)
    }
}

@Composable
private fun HeroPicture(
    series: List<HomeSeries>,
    pager: PagerState,
    frame: PictureFrame,
    actions: HomeActions,
    modifier: Modifier,
) {
    val item = series.getOrNull(pager.targetPage) ?: series.first()
    val color = movingCoverColors(item.cover).container
    Pictures(
        series = series,
        pager = pager,
        frame = frame,
        actions = actions,
        modifier = modifier.then(appLook.pictureEdge(PictureEdge.FOOT, item.share?.toFloat() ?: 0f, color)),
    )
}

/** What the picture is of, Continue, Home's words and the covers of the others. */
@Composable
private fun HeroText(series: List<HomeSeries>, pager: PagerState, frame: PictureFrame, actions: HomeActions) {
    val item = series.getOrNull(pager.targetPage) ?: series.first()
    val cover = movingCoverColors(item.cover)
    val look = appLook
    Column {
        HeroName(item, actions)
        // Its room stays when a caught-up one is swiped to
        val toRead = item.takeUnless { it.isUpToDate } ?: series.firstOrNull { !it.isUpToDate }
        if (toRead != null) {
            val button = continueButton(toRead, cover) {
                actions.read(toRead, toRead.page?.file?.let(PageImages::get), frame.rect)
            }
            val room = if (item.isUpToDate) Modifier.onlyMeasured() else Modifier
            look.mainButton(button, room.padding(top = 12.dp))
        }
        HomeWordsSlot(Modifier.padding(top = 8.dp))
        if (series.size > 1) CoverStrip(series, pager, actions)
    }
}

/** What goes on with [series], or gets its source where that is missing. Not [numbered] it doesn't say the chapter. */
@Composable
internal fun continueButton(
    series: HomeSeries,
    colors: CoverColors,
    numbered: Boolean = true,
    read: () -> Unit,
): MainButton {
    val getSource = rememberGetSource(series)
    if (series.isMissing && getSource == null) return notDownloadedButton()
    val label =
        stringResource(if (getSource == null) MR.strings.neiro_home_continue else MR.strings.neiro_sources_get_one)
    val number =
        series.chapterNumber.takeIf { numbered && it >= 0 && getSource == null }?.let { formatChapterNumber(it) }
    val nearby = rememberNearbyChapters(series.mangaId, read)
    return MainButton(
        label = label,
        number = number,
        together = number?.let { stringResource(MR.strings.neiro_home_continue_numbered, it) } ?: label,
        container = colors.container,
        content = colors.content,
        onClick = getSource?.get ?: read,
        enabled = getSource?.running != true,
        hold = nearby.takeIf { getSource == null },
    )
}

/**
 * The [picture] at the top of the screen, whose status bar is [top] high, as high as [rest] under it leaves it of
 * [height], so both show without scrolling where the screen allows, and [under] too: all of it while the picture keeps a
 * third of the height, and its covers while it keeps a quarter; [most] of the height at the most. On its side it takes all of the [height], with [rest] beside its foot.
 */
@Composable
internal fun PictureAndRest(
    edge: PictureEdge,
    height: Dp,
    under: TryNextRoom?,
    top: Dp,
    modifier: Modifier = Modifier,
    most: Float = 0.7f,
    picture: @Composable () -> Unit,
    rest: @Composable () -> Unit,
) {
    Layout(
        content = {
            Box { picture() }
            Column { rest() }
        },
        modifier = modifier,
    ) { (pictures, column), constraints ->
        val width = constraints.maxWidth
        val beside = edge == PictureEdge.END
        val wide = if (beside) (width * 0.52f).roundToInt() else width
        val text = column.measure(Constraints.fixedWidth(if (beside) width - wide else width))
        val high = if (beside) {
            maxOf(height.roundToPx(), top.roundToPx() + text.height)
        } else {
            // Clear of the bar
            val free = (height - 8.dp).roundToPx() - text.height
            (free - (under?.all ?: 0.dp).roundToPx())
                .coerceAtLeast(minOf(free - (under?.covers ?: 0.dp).roundToPx(), (height * 0.36f).roundToPx()))
                .coerceAtMost(min(height * most, top + width.toDp() * 1.4f).roundToPx())
                .coerceAtLeast((height * 0.26f).roundToPx())
        }
        val shown = pictures.measure(Constraints.fixed(wide, high))
        layout(width, if (beside) high else high + text.height) {
            shown.placeRelative(0, 0)
            text.placeRelative(width - text.width, if (beside) high - text.height else high)
        }
    }
}

/** The name and the chapter of [item], as high with every series: the picture keeps its height, and all its place. */
@Composable
private fun HeroName(item: HomeSeries, actions: HomeActions) {
    Row(Modifier.padding(start = appLook.margin, end = appLook.margin - 12.dp, top = 12.dp)) {
        Box(Modifier.weight(1f), Alignment.BottomStart) {
            // A short name shows in its full size
            Column(Modifier.onlyMeasured()) {
                appLook.title("A", Modifier, onOneLine = true)
                ChapterLine(item, MaterialTheme.typography.bodyMedium)
            }
            AnimatedContent(
                targetState = item,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                contentAlignment = Alignment.BottomStart,
                contentKey = { it.mangaId },
                label = "homeSeries",
            ) { NameAndChapter(it) }
        }
        HomeMenuBox(menuOf(item, actions)) { openMenu ->
            IconButton(onClick = openMenu) {
                Icon(
                    MaterialSymbols.Rounded.MoreVert,
                    contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                )
            }
        }
    }
}

/** Takes its room without showing. */
private fun Modifier.onlyMeasured(): Modifier = clearAndSetSemantics {}.layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {}
}

/** The covers of what is being read, with the look's mark at the one above, which moves along as that is swiped. */
@Composable
private fun CoverStrip(series: List<HomeSeries>, pager: PagerState, actions: HomeActions) {
    val look = appLook
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val current = pager.targetPage
    val step = SMALL_COVER + look.gap
    LaunchedEffect(current) {
        val middle = with(density) { (look.margin + step * current + SMALL_COVER / 2).toPx() }
        scroll.animateScrollTo((middle - scroll.viewportSize / 2).toInt().coerceAtLeast(0))
    }
    val mark = look.stripMark {
        val left = (look.margin + step * (pager.currentPage + pager.currentPageOffsetFraction)).toPx() - scroll.value
        ComposeRect(Offset(left, 0f), Size(SMALL_COVER.toPx(), SMALL_COVER.toPx() / MangaCover.Book.ratio))
    }
    Row(
        modifier = Modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .clipToBounds()
            .then(mark)
            .keepHorizontalSwipes(scroll)
            .horizontalScroll(scroll)
            .padding(start = look.margin, end = look.margin, bottom = look.stripFoot),
        horizontalArrangement = Arrangement.spacedBy(look.gap),
    ) {
        series.forEachIndexed { index, item ->
            key(item.mangaId) {
                HomeMenuBox(menuOf(item, actions)) { openMenu ->
                    val state = stateOf(item)
                    Box {
                        look.cover(
                            item.cover,
                            item.title,
                            Modifier
                                .width(SMALL_COVER)
                                .alpha(if (item.isUpToDate) CAUGHT_UP else 1f)
                                .semantics {
                                    selected = index == current
                                    if (state != null) stateDescription = state
                                }
                                .seriesClick(item.title, null, openMenu) {
                                    scope.launch { pager.animateScrollToPage(index) }
                                },
                        )
                        NewCount(item)
                    }
                }
            }
        }
    }
}

/** What a picture of [series] says besides its name. */
@Composable
internal fun stateOf(series: HomeSeries): String? = when {
    series.isUpToDate -> stringResource(MR.strings.neiro_story_up_to_date)
    series.newCount > 0 ->
        pluralStringResource(MR.plurals.notification_chapters_generic, series.newCount, series.newCount)
    else -> null
}

/** How many chapters of [series] are new, on its picture. */
@Composable
internal fun BoxScope.NewCount(series: HomeSeries) {
    if (series.newCount == 0) return
    NewBadge(
        TabMark(series.newCount),
        Modifier
            // Clear of the mark round the cover shown
            .align(Alignment.TopEnd)
            .padding(6.dp)
            .background(lookColors.bg, CircleShape)
            .padding(2.dp)
            .clearAndSetSemantics {},
    )
}

/** How much a caught-up series' picture shows. */
internal const val CAUGHT_UP = 0.4f

private val SMALL_COVER = 64.dp
