package neiro.look.cut

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalSlider
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.domain.manga.model.readingMode
import eu.kanade.presentation.reader.appbars.ReaderTopBar
import eu.kanade.presentation.reader.components.AutoScrollControls
import eu.kanade.presentation.reader.components.ChapterNavigatorType
import eu.kanade.tachiyomi.data.coil.toPx
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.cut.Settings
import mihon.icons.custommaterialsymbols.rounded.CropOff
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Crop
import mihon.icons.materialsymbols.rounded.SkipNext
import mihon.icons.materialsymbols.rounded.SkipPrevious
import neiro.bgm.readerBgmBarAnchor
import neiro.look.LookReaderBars
import neiro.look.lookColors
import neiro.reader.titleTouch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

/** The reader's menu: solid bars, the chapter's pages as small panels that fill up, and the settings with their names. */
@Composable
internal fun CutReaderBars(bars: LookReaderBars) {
    val colors = lookColors
    val sides = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    Column(Modifier.fillMaxHeight()) {
        AnimatedVisibility(
            visible = bars.visible,
            enter = slideInVertically(slide) { -it } + fadeIn(fade),
            exit = slideOutVertically(slide) { -it } + fadeOut(fade),
        ) {
            ReaderTopBar(
                modifier = Modifier
                    .background(colors.bg)
                    .then(titleTouch(bars.onClickTopAppBar))
                    .readerBgmBarAnchor(),
                mangaTitle = bars.mangaTitle,
                chapterTitle = bars.chapterTitle,
                navigateUp = bars.navigateUp,
                bookmarked = bars.bookmarked,
                onToggleBookmarked = bars.onToggleBookmarked,
                onOpenInWebView = bars.onOpenInWebView,
                onOpenInBrowser = bars.onOpenInBrowser,
                onShare = bars.onShare,
            )
        }
        val isFlat = bars.navigatorType.isHorizontal()
        if (isFlat) {
            Spacer(Modifier.weight(1f))
        } else {
            SideNavigator(
                bars,
                Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(sides.only(WindowInsetsSides.Horizontal)),
            )
        }
        AnimatedVisibility(
            visible = bars.visible,
            enter = slideInVertically(slide) { it } + fadeIn(fade),
            exit = slideOutVertically(slide) { it } + fadeOut(fade),
        ) {
            Column {
                if (bars.showAutoScrollControls && isFlat) {
                    AutoScrollControls(
                        onFaster = bars.onAutoScrollFaster,
                        onStart = bars.onStartAutoScroll,
                        onSlower = bars.onAutoScrollSlower,
                        modifier = Modifier
                            .align(AbsoluteAlignment.Right)
                            .windowInsetsPadding(sides.only(WindowInsetsSides.Right))
                            .padding(bottom = 8.dp),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.bg)
                        .pointerInput(Unit) {}
                        .windowInsetsPadding(sides.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isFlat) PageNavigator(bars)
                    PanelRow(
                        listOf(
                            PanelAction(
                                label = stringResource(MR.strings.viewer),
                                icon = bars.readingMode.icon,
                                onClick = bars.onClickReadingMode,
                            ),
                            PanelAction(
                                label = stringResource(MR.strings.rotation_type),
                                icon = bars.orientation.icon,
                                onClick = bars.onClickOrientation,
                            ),
                            PanelAction(
                                label = stringResource(MR.strings.pref_crop_borders),
                                icon = if (bars.cropEnabled) {
                                    MaterialSymbols.Rounded.Crop
                                } else {
                                    CustomMaterialSymbols.Rounded.CropOff
                                },
                                isOn = bars.cropEnabled,
                                onClick = bars.onClickCropBorder,
                            ),
                            PanelAction(
                                label = stringResource(MR.strings.action_settings),
                                icon = CustomMaterialSymbols.Cut.Settings,
                                onClick = bars.onClickSettings,
                            ),
                        ),
                    )
                }
            }
        }
    }
}

/** Mihon's slider state for the pages, with its ticks while the page is dragged; null for a single page. */
@Composable
private fun rememberPages(bars: LookReaderBars, interactions: MutableInteractionSource): SliderState? {
    val haptic = LocalHapticFeedback.current
    val isDragged by interactions.collectIsDraggedAsState()
    LaunchedEffect(bars.currentPage) {
        if (isDragged) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    if (bars.totalPages <= 1) return null
    val state = key(bars.totalPages) {
        rememberSliderState(
            value = bars.currentPage.toFloat(),
            steps = bars.totalPages - 2,
            trackRange = 1f..bars.totalPages.toFloat(),
        )
    }
    state.value = bars.currentPage.toFloat()
    return state
}

/** The chapter before, the pages, the chapter after: three panels, in the direction the chapter reads. */
@Composable
private fun PageNavigator(bars: LookReaderBars) {
    val interactions = remember { MutableInteractionSource() }
    val state = rememberPages(bars, interactions)
    val direction = if (bars.navigatorType == ChapterNavigatorType.HORIZONTAL_RTL) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Row(horizontalArrangement = gutterOf(NAVIGATOR), verticalAlignment = Alignment.CenterVertically) {
            ChapterStep(isNext = false, bars, start = false, end = true)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(NAVIGATOR)
                    .panel(lookColors.tone)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state == null) return@Row
                PageNumber(bars.currentPage, bars.totalPages)
                Slider(
                    state = state,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    onValueChange = { bars.onPageIndexChange(it.roundToInt() - 1) },
                    onValueChangeFinished = bars.onPageIndexChangeFinished,
                    interactionSource = interactions,
                    thumb = { PageThumb(bars) },
                    track = { PageTrack(it, bars) },
                )
                PageNumber(bars.totalPages, bars.totalPages)
            }
            ChapterStep(isNext = true, bars, start = true, end = false)
        }
    }
}

/** Pages are panels when there are few enough of them to see; a strip has no pages of its own. */
private val LookReaderBars.showsPages: Boolean
    get() = totalPages <= MOST_PANELS && readingMode.type !is ReadingMode.ViewerType.Webtoon

@Composable
private fun PageThumb(bars: LookReaderBars) {
    if (bars.showsPages) {
        Spacer(Modifier.size(1.dp, 28.dp))
    } else {
        Spacer(Modifier.size(20.dp, 28.dp).panel(lookColors.ink))
    }
}

@Composable
private fun PageTrack(state: SliderState, bars: LookReaderBars) {
    val colors = lookColors
    val rest = colors.ink.copy(alpha = 0.22f)
    val total = bars.totalPages
    if (!bars.showsPages) {
        val part = (state.value - 1f) / (total - 1)
        Spacer(Modifier.fillMaxWidth().height(6.dp).splitBar(part, colors.ink, rest))
        return
    }
    Spacer(
        Modifier.fillMaxWidth().height(22.dp).drawWithCache {
            val lean = 4.dp.toPx()
            val gap = if (total > 24) 1.5.dp.toPx() else 2.5.dp.toPx()
            val step = (size.width - lean + gap) / total
            val pages = List(total) { i ->
                Path().apply { panel(i * step, 0f, i * step + step - gap + lean, size.height, lean) }
            }
            onDrawBehind {
                val shown = state.value.roundToInt()
                val draw: DrawScope.() -> Unit = {
                    pages.forEachIndexed { i, page -> drawPath(page, if (i < shown) colors.ink else rest) }
                }
                if (layoutDirection == LayoutDirection.Rtl) scale(-1f, 1f, block = draw) else draw()
            }
        },
    )
}

/** A page's number; as wide as the last one's, so nothing shifts. */
@Composable
private fun PageNumber(page: Int, total: Int) {
    val style = CutType.heading.sized(18.sp).copy(fontFeatureSettings = "tnum")
    Box(contentAlignment = Alignment.Center) {
        Text(page.toString(), color = lookColors.ink, style = style, maxLines = 1)
        Text(
            text = total.toString(),
            modifier = Modifier.clearAndSetSemantics {},
            color = Color.Transparent,
            style = style,
            maxLines = 1,
        )
    }
}

@Composable
private fun ChapterStep(isNext: Boolean, bars: LookReaderBars, start: Boolean, end: Boolean) {
    val colors = lookColors
    val enabled = if (isNext) bars.enabledNext else bars.enabledPrevious
    val isTurned = !bars.navigatorType.isHorizontal()
    Box(
        modifier = Modifier
            .size(if (isTurned) 48.dp else 58.dp, NAVIGATOR)
            .then(if (isTurned) Modifier.background(colors.bg) else Modifier)
            .clip(remember(start, end) { PanelShape(start, end) })
            .background(colors.tone)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = if (isNext) bars.onNextChapter else bars.onPreviousChapter,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val isMirrored = LocalLayoutDirection.current == LayoutDirection.Rtl && !isTurned
        Icon(
            imageVector = if (isNext) MaterialSymbols.Rounded.SkipNext else MaterialSymbols.Rounded.SkipPrevious,
            contentDescription = stringResource(
                if (isNext) MR.strings.action_next_chapter else MR.strings.action_previous_chapter,
            ),
            modifier = Modifier.graphicsLayer {
                if (isMirrored) scaleX = -1f
                if (isTurned) rotationZ = 90f
            },
            tint = if (enabled) colors.ink else colors.ink.copy(alpha = 0.3f),
        )
    }
}

/** The same upright at a side of the screen, for those who have set it there. */
@Composable
private fun SideNavigator(bars: LookReaderBars, modifier: Modifier) {
    val isLeft = bars.navigatorType == ChapterNavigatorType.VERTICAL_LEFT
    CompositionLocalProvider(LocalLayoutDirection provides if (isLeft) LayoutDirection.Ltr else LayoutDirection.Rtl) {
        Row(modifier) {
            AnimatedVisibility(
                visible = bars.visible,
                enter = slideInHorizontally(slide) { if (isLeft) -it else it } + fadeIn(fade),
                exit = slideOutHorizontally(slide) { if (isLeft) -it else it } + fadeOut(fade),
            ) {
                Box(Modifier.fillMaxHeight().padding(start = 8.dp), contentAlignment = Alignment.BottomCenter) {
                    UprightPages(bars, Modifier.fillMaxHeight(bars.verticalNavigatorHeight))
                }
            }
            AnimatedVisibility(
                visible = bars.visible && bars.showAutoScrollControls,
                modifier = Modifier.weight(1f).fillMaxHeight(),
                enter = slideInVertically(slide) { it } + fadeIn(fade),
                exit = slideOutVertically(slide) { it } + fadeOut(fade),
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    AutoScrollControls(
                        onFaster = bars.onAutoScrollFaster,
                        onStart = bars.onStartAutoScroll,
                        onSlower = bars.onAutoScrollSlower,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UprightPages(bars: LookReaderBars, modifier: Modifier) {
    val colors = lookColors
    val interactions = remember { MutableInteractionSource() }
    val state = rememberPages(bars, interactions)
    Column(
        modifier = modifier.padding(vertical = 8.dp).background(colors.bg).padding(Gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Gutter),
    ) {
        ChapterStep(isNext = false, bars, start = false, end = false)
        Column(
            modifier = Modifier.weight(1f).width(48.dp).background(colors.tone).padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state == null) return@Column
            PageNumber(bars.currentPage, bars.totalPages)
            VerticalSlider(
                state = state,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                onValueChange = { bars.onPageIndexChange(it.roundToInt() - 1) },
                onValueChangeFinished = bars.onPageIndexChangeFinished,
                interactionSource = interactions,
                thumb = { Spacer(Modifier.size(28.dp, 14.dp).background(colors.ink)) },
                track = { UprightTrack(it, bars.totalPages) },
            )
            PageNumber(bars.totalPages, bars.totalPages)
        }
        ChapterStep(isNext = true, bars, start = false, end = false)
    }
}

@Composable
private fun UprightTrack(state: SliderState, total: Int) {
    val ink = lookColors.ink
    Spacer(
        Modifier.width(6.dp).fillMaxHeight().drawBehind {
            val at = (state.value - 1f) / (total - 1) * size.height
            drawRect(ink, alpha = 0.22f)
            drawRect(ink, size = size.copy(height = at))
        },
    )
}

private val slide = tween<IntOffset>(200, easing = CutEasing)
private val fade = tween<Float>(150)
private val NAVIGATOR = 48.dp
private const val MOST_PANELS = 40
