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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.formatChapterNumber
import kotlinx.coroutines.launch
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MigrationConfigRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.MoreVert
import neiro.chapters.rememberNearbyChapters
import neiro.home.HomeFit.Companion.homeFit
import neiro.look.CoverColors
import neiro.look.LookMenuBox
import neiro.look.MainButton
import neiro.look.NewBadge
import neiro.look.PictureEdge
import neiro.look.TabMark
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.movingCoverColors
import neiro.setup.rememberGetSource
import neiro.story.getSourceButton
import neiro.story.notDownloadedButton
import neiro.ui.keepHorizontalSwipes
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import androidx.compose.ui.geometry.Rect as ComposeRect

/**
 * The picture with the series' name, Continue, Home's words and the covers of the others under it, then the page's
 * [next], given how wide its covers are; all of it as high as [HomeFit] has it for a page [height] high. Without a
 * [next] the picture gets its room.
 */
@Composable
internal fun Hero(
    series: List<HomeSeries>,
    pager: PagerState,
    height: Dp,
    top: Dp,
    actions: HomeActions,
    next: (@Composable (cover: Dp) -> Unit)?,
    onPictureHeight: (Int) -> Unit,
) {
    SubcomposeLayout { constraints ->
        val width = constraints.maxWidth
        fun part(part: HeroPart, high: Int? = null, content: @Composable () -> Unit) =
            subcompose(part, content).single()
                .measure(if (high == null) Constraints.fixedWidth(width) else Constraints.fixed(width, high))

        val text = part(HeroPart.TEXT) { HeroText(series, pager, actions) }
        val strip = if (series.size > 1) part(HeroPart.STRIP) { CoverStrip(series, pager, actions) } else null
        val fit = homeFit(
            width = width,
            top = top.roundToPx(),
            room = height.roundToPx() - text.height,
            strip = strip?.height ?: 0,
            next = next?.let { part(HeroPart.NEXT_ROOM) { TryNextRoom(Modifier.onlyMeasured()) }.height },
        )
        val picture = part(HeroPart.PICTURE, fit.picture) {
            HeroPicture(series, pager, actions, Modifier.onSizeChanged { onPictureHeight(it.height) })
        }
        val under = next?.let { part(HeroPart.NEXT) { Column { it(fit.cover.toDp()) } } }
        val parts = listOfNotNull(picture, text, strip.takeIf { fit.hasStrip }, under)
        layout(width, parts.sumOf { it.height }) {
            parts.fold(0) { y, it ->
                it.placeRelative(0, y)
                y + it.height
            }
        }
    }
}

private enum class HeroPart { TEXT, STRIP, NEXT_ROOM, PICTURE, NEXT }

@Composable
private fun HeroPicture(series: List<HomeSeries>, pager: PagerState, actions: HomeActions, modifier: Modifier) {
    val item = series.getOrNull(pager.targetPage) ?: series.first()
    val color = movingCoverColors(item.cover).container
    Pictures(
        series = series,
        pager = pager,
        actions = actions,
        modifier = modifier.then(appLook.pictureEdge(PictureEdge.FOOT, item.share?.toFloat() ?: 0f, color)),
    )
}

/** What the picture is of, Continue and Home's words. */
@Composable
private fun HeroText(series: List<HomeSeries>, pager: PagerState, actions: HomeActions) {
    val item = series.getOrNull(pager.targetPage) ?: series.first()
    val cover = movingCoverColors(item.cover)
    val look = appLook
    Column {
        HeroName(item, actions)
        // Its room stays when a caught-up one is swiped to
        val toRead = item.takeUnless { it.isUpToDate } ?: series.firstOrNull { !it.isUpToDate }
        if (toRead != null) {
            val button = continueButton(toRead, cover) {
                actions.read(toRead, toRead.page?.file?.let(PageImages::get))
            }
            val room = if (item.isUpToDate) Modifier.onlyMeasured() else Modifier
            look.mainButton(button, room.padding(top = 12.dp))
        }
        if (onHome()) HomeWordsSlot(Modifier.padding(top = 8.dp)) else Spacer(Modifier.height(8.dp))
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
    val navigator = LocalNavigator.current
    val getSource = rememberGetSource(
        series.key.source,
        series.mangaId,
        series.chapterId,
        onMigrate = { navigator.push(MigrationConfigRoute(series.mangaId)) }.takeIf { series.cover.isMangaFavorite },
        // The line over the tabs is of the library's
        says = !series.cover.isMangaFavorite,
    )
    if (getSource != null) return getSourceButton(getSource, colors)
    if (series.isMissing) return notDownloadedButton()
    val label = stringResource(MR.strings.neiro_home_continue)
    val number = series.chapterNumber.takeIf { numbered && it >= 0 }?.let { formatChapterNumber(it) }
    return MainButton(
        label = label,
        number = number,
        together = number?.let { stringResource(MR.strings.neiro_home_continue_numbered, it) } ?: label,
        container = colors.container,
        content = colors.content,
        onClick = read,
        hold = rememberNearbyChapters(series.mangaId, read),
    )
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
        LookMenuBox(menuOf(item, actions)) { openMenu ->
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
            .padding(top = 8.dp)
            .fillMaxWidth()
            .clipToBounds()
            .then(mark)
            .keepHorizontalSwipes(scroll)
            .horizontalScroll(scroll)
            .padding(start = look.margin, end = look.margin, bottom = maxOf(look.stripFoot, 6.dp)),
        horizontalArrangement = Arrangement.spacedBy(look.gap),
    ) {
        series.forEachIndexed { index, item ->
            key(item.mangaId) {
                LookMenuBox(menuOf(item, actions)) { openMenu ->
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
