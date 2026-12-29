package neiro.look.line

import androidx.activity.compose.LocalActivity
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.reader.appbars.ReaderTopBar
import eu.kanade.presentation.reader.components.AutoScrollControls
import eu.kanade.presentation.reader.components.ChapterNavigatorType
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.line.Settings
import mihon.icons.custommaterialsymbols.rounded.CropOff
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Crop
import mihon.icons.materialsymbols.rounded.Settings
import mihon.icons.materialsymbols.rounded.SkipNext
import mihon.icons.materialsymbols.rounded.SkipPrevious
import neiro.bgm.readerBgmBarAnchor
import neiro.home.CoverColors
import neiro.home.movingCoverColors
import neiro.look.LookEasing
import neiro.look.LookReaderBars
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.messages.messagesOverThis
import neiro.reader.titleTouch
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

/** The page's own ground above and below it, and the line through the chapter with the page's number on it. */
@Composable
internal fun LineReaderBars(bars: LookReaderBars) {
    val colors = lookColors
    val cover = readerColors()
    val sides = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    val slide = tween<IntOffset>(200, easing = LookEasing)
    val fade = tween<Float>(150)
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
        val horizontal = bars.navigatorType.isHorizontal()
        if (horizontal) Spacer(Modifier.weight(1f)) else Standing(bars, cover, Modifier.weight(1f))
        AnimatedVisibility(
            visible = bars.visible,
            enter = slideInVertically(slide) { it } + fadeIn(fade),
            exit = slideOutVertically(slide) { it } + fadeOut(fade),
        ) {
            Column(messagesOverThis()) {
                if (bars.showAutoScrollControls && horizontal) {
                    AutoScrollControls(
                        onFaster = bars.onAutoScrollFaster,
                        onStart = bars.onStartAutoScroll,
                        onSlower = bars.onAutoScrollSlower,
                        modifier = Modifier
                            .align(AbsoluteAlignment.Right)
                            .windowInsetsPadding(sides.only(WindowInsetsSides.Horizontal))
                            .padding(bottom = 8.dp),
                    )
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.bg)
                        // Touches between the buttons don't reach the page
                        .pointerInput(Unit) {}
                        .windowInsetsPadding(sides.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
                ) {
                    if (horizontal) Lying(bars, cover)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 4.dp)) {
                        Tool(bars.readingMode.icon, MR.strings.viewer, bars.onClickReadingMode)
                        Tool(bars.orientation.icon, MR.strings.rotation_type, bars.onClickOrientation)
                        Tool(
                            if (bars.cropEnabled) {
                                MaterialSymbols.Rounded.Crop
                            } else {
                                CustomMaterialSymbols.Rounded.CropOff
                            },
                            MR.strings.pref_crop_borders,
                            bars.onClickCropBorder,
                        )
                        Tool(
                            CustomMaterialSymbols.Line.Settings,
                            MR.strings.action_settings,
                            bars.onClickSettings,
                        )
                    }
                }
            }
        }
    }
}

/** The colour of the series being read; the theme's outside the reader. */
@Composable
private fun readerColors(): CoverColors {
    val manga = (LocalActivity.current as? ReaderActivity)?.viewModel?.manga
    val colors = lookColors
    return manga?.let { movingCoverColors(it.asMangaCover()) }
        ?: CoverColors(colors.accent, colors.onAccent, isLoaded = false)
}

@Composable
private fun RowScope.Tool(icon: ImageVector, name: StringResource, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .weight(1f)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = lookColors.ink)
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        BasicText(
            text = stringResource(name),
            modifier = Modifier.padding(top = 2.dp),
            style = MaterialTheme.typography.bodySmall.copy(color = lookColors.mid),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // Four names side by side: smaller rather than cut off where the text is large
            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp / scale, maxFontSize = 13.sp, stepSize = 0.5.sp),
        )
    }
}

/** A tick under the finger for every page the slider passes. */
@Composable
private fun PageTicks(page: Int, source: MutableInteractionSource) {
    val haptic = LocalHapticFeedback.current
    val dragged by source.collectIsDraggedAsState()
    LaunchedEffect(page) { if (dragged) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
}

@Composable
private fun ChapterButton(previous: Boolean, bars: LookReaderBars, turned: Float = 0f, mirrored: Boolean = false) {
    IconButton(
        onClick = if (previous) bars.onPreviousChapter else bars.onNextChapter,
        enabled = if (previous) bars.enabledPrevious else bars.enabledNext,
    ) {
        Icon(
            // The arrows point along the line, which follows the reading direction
            if (previous != mirrored) MaterialSymbols.Rounded.SkipPrevious else MaterialSymbols.Rounded.SkipNext,
            contentDescription = stringResource(
                if (previous) MR.strings.action_previous_chapter else MR.strings.action_next_chapter,
            ),
            modifier = Modifier.rotate(turned),
        )
    }
}

@Composable
private fun Total(bars: LookReaderBars) {
    Text(bars.totalPages.toString().localDigits(), color = lookColors.mid, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun Lying(bars: LookReaderBars, cover: CoverColors) {
    val source = remember { MutableInteractionSource() }
    PageTicks(bars.currentPage, source)
    val rtl = bars.navigatorType == ChapterNavigatorType.HORIZONTAL_RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChapterButton(previous = true, bars, mirrored = rtl)
            if (bars.totalPages > 1) {
                LineSlider(
                    value = bars.currentPage,
                    onValueChange = { bars.onPageIndexChange(it - 1) },
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    enabled = true,
                    range = 1..bars.totalPages,
                    steps = bars.totalPages - 2,
                    onValueChangeFinished = bars.onPageIndexChangeFinished,
                    interactionSource = source,
                    color = cover.container,
                    onColor = cover.content,
                    thumbWidth = 52.dp,
                    thumbHeight = 36.dp,
                    name = bars.currentPage.toString().localDigits(),
                )
                Box(Modifier.padding(start = 8.dp)) { Total(bars) }
            } else {
                Spacer(Modifier.weight(1f))
            }
            ChapterButton(previous = false, bars, mirrored = rtl)
        }
    }
}

/** The slider standing at the page's side. */
@Composable
private fun Standing(bars: LookReaderBars, cover: CoverColors, modifier: Modifier) {
    val left = bars.navigatorType == ChapterNavigatorType.VERTICAL_LEFT
    val slide = tween<IntOffset>(200, easing = LookEasing)
    val fade = tween<Float>(150)
    CompositionLocalProvider(LocalLayoutDirection provides if (left) LayoutDirection.Ltr else LayoutDirection.Rtl) {
        Row(
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
                ),
        ) {
            AnimatedVisibility(
                visible = bars.visible,
                enter = slideInHorizontally(slide) { if (left) -it else it } + fadeIn(fade),
                exit = slideOutHorizontally(slide) { if (left) -it else it } + fadeOut(fade),
            ) {
                Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    Column(
                        Modifier
                            .fillMaxHeight(bars.verticalNavigatorHeight)
                            .width(56.dp)
                            .background(lookColors.bg)
                            .pointerInput(Unit) {},
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ChapterButton(previous = true, bars, turned = 90f)
                        if (bars.totalPages > 1) {
                            BoxWithConstraints(Modifier.weight(1f)) {
                                // A screen on its side has room for the slider alone
                                val roomy = maxHeight > 140.dp
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    StandingSlider(bars, cover, Modifier.weight(1f))
                                    if (roomy) Box(Modifier.padding(top = 4.dp)) { Total(bars) }
                                }
                            }
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        ChapterButton(previous = false, bars, turned = 90f)
                    }
                }
            }
            // Across from the slider rather than in the bottom bar, which would lift its foot off the bar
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
private fun StandingSlider(bars: LookReaderBars, cover: CoverColors, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    PageTicks(bars.currentPage, source)
    val rule = lookColors.rule
    val state = key(bars.totalPages) {
        rememberSliderState(
            value = bars.currentPage.toFloat(),
            steps = bars.totalPages - 2,
            trackRange = 1f..bars.totalPages.toFloat(),
        )
    }
    state.value = bars.currentPage.toFloat()
    VerticalSlider(
        state = state,
        modifier = modifier,
        onValueChange = { bars.onPageIndexChange(it.roundToInt() - 1) },
        onValueChangeFinished = bars.onPageIndexChangeFinished,
        interactionSource = source,
        thumb = {
            Box(
                modifier = Modifier.size(width = 40.dp, height = 44.dp).drawBehind {
                    drawPath(
                        beadPath(
                            left = 0f,
                            right = size.height,
                            cy = center.x,
                            height = size.width,
                            run = 10.dp.toPx(),
                            before = 2.25.dp.toPx(),
                            after = LineThin.toPx() / 2,
                            overlap = 2.dp.toPx(),
                        ).stood(),
                        cover.container,
                    )
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    bars.currentPage.toString().localDigits(),
                    color = cover.content,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        },
        track = {
            Box(
                Modifier.fillMaxHeight().width(40.dp).drawBehind {
                    val share = (state.value - 1f) / (bars.totalPages - 1)
                    // The track goes from the bead's middle to its middle: the line reaches on to the ends
                    val out = 22.dp.toPx()
                    val end = size.height * share - out - 10.dp.toPx() + 1f
                    restLine(-out, size.height + out, center.x, rule, vertical = true)
                    val whole = size.height + out * 2
                    if (end + out > 0f) {
                        val way = wayPath(
                            whole,
                            (end + out) / whole,
                            center.x,
                            LineThin.toPx(),
                            4.5.dp.toPx(),
                        )
                        way?.stood()?.let { path ->
                            drawContext.transform.translate(0f, -out)
                            drawPath(path, cover.container)
                            drawContext.transform.translate(0f, out)
                        }
                    }
                },
            )
        },
    )
}
