package neiro.story

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.UpIcon
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Label
import mihon.icons.materialsymbols.rounded.EditNote
import mihon.icons.materialsymbols.rounded.HourglassEmpty
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Share
import mihon.icons.materialsymbols.rounded.SwapCalls
import mihon.icons.materialsymbols.rounded.Sync
import neiro.chapters.ChapterSheet
import neiro.chapters.ChapterSheetSection
import neiro.home.ClockVeil
import neiro.look.CoverLands
import neiro.look.LocalPaneWidth
import neiro.look.PictureEdge
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.rememberStill
import neiro.look.windowWidth
import neiro.related.RelatedTitlesSheetHost
import neiro.related.neiroMangaOverflowActions
import neiro.ui.RefreshLine
import neiro.ui.scrollToTopOnTap
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The bar with Back, the series' name, how far it is read and the menu. It comes in once the header's own menu has left the
 * screen; until then only the clock gets a ground when something goes under it. [isPane]: it stands over the series
 * alone, which the chapters are beside. False while selecting, when Mihon's toolbar shows.
 */
@Composable
fun StoryBar(story: Story, isPane: Boolean, modifier: Modifier = Modifier): Boolean {
    StorySheets(story)
    val view = story.view
    val list = view.list ?: return false
    val top = clockHeight()
    val density = LocalDensity.current
    val high = barHeight()
    val isSelecting = story.state.isAnySelected
    SideEffect { view.barHeight = if (isPane) 0 else with(density) { (top + high).roundToPx() } }
    // The header's menu stands right under the clock
    val isShown by remember(view, density, top) {
        val menuFoot = with(density) { (top + MENU).toPx() }
        derivedStateOf { view.scrolled() >= menuFoot }
    }
    val isOnBanner = isClockOnBanner(view, isPane) && !isSelecting && !isShown
    SideEffect { view.isClockOnBanner = isOnBanner }
    val ground = lookColors.bg
    if (isPane) {
        ClockVeil(top, Modifier.besidePane(), { ground }) { list.leftTop(density) }
    }
    if (isSelecting) return false

    val shown =
        animateFloatAsState(if (isShown) 1f else 0f, if (rememberStill()) snap() else tween(BAR_MS), label = "bar")
    SideEffect { view.bar = shown }
    val isThere by remember(shown) { derivedStateOf { shown.value > 0f } }
    Box(modifier.then(if (isPane) overPane() else Modifier).fillMaxWidth().height(top + high)) {
        val veil by animateColorAsState(if (isOnBanner) Color.Black else ground, tween(BAR_MS), label = "clock")
        ClockVeil(top, Modifier.fillMaxWidth(), { veil }) {
            // Whole when the cover comes under it
            val under = (view.scrolled() / with(density) { COVER_TOP.toPx() }).coerceAtMost(1f)
            if (isOnBanner) under * ON_BANNER else under
        }
        if (isThere) Bar(story, isPane, list, Modifier.graphicsLayer { alpha = shown.value }.background(ground))
        // At the bar's foot, or the status bar's
        RefreshLine(
            story.state.isRefreshingData,
            if (isShown) Modifier.align(Alignment.BottomCenter) else Modifier.padding(top = top),
        )
    }
    return true
}

@Composable
private fun Bar(story: Story, isPane: Boolean, list: LazyListState, modifier: Modifier) = Row(
    modifier = modifier
        // The series behind it takes no taps through it
        .then(if (isPane) Modifier.pointerInput(Unit) {} else scrollToTopOnTap(list))
        .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
        .height(barHeight())
        .fillMaxWidth()
        .padding(horizontal = MENU_SIDE),
    verticalAlignment = Alignment.CenterVertically,
) {
    IconButton(onClick = story.actions.onBack) { UpIcon() }
    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
        val name = story.manga.title
        Text(
            text = name,
            style = appLook.fitted(MaterialTheme.typography.titleMedium, name),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = readOf(story),
            style = MaterialTheme.typography.bodySmall,
            color = lookColors.mid,
            maxLines = 1,
        )
    }
    StoryMenu(story, isPane)
}

/** What can be done with the series; [beside] its chapters or over them. */
@Composable
internal fun StoryMenu(story: Story, beside: Boolean) = Box { AppBarActions(menu(story, beside)) }

/** Whether the status bar's signs go by the header's banner: until the middle of its slanted or fading foot is up there. */
@Composable
private fun isClockOnBanner(view: StoryView, isPane: Boolean): Boolean {
    if (view.banner == null || !hasClock(isPane) || clockHeight() == 0.dp) return false
    val look = appLook
    val density = LocalDensity.current
    val width = windowWidth()
    val isOn by remember(view, look, density, width) {
        val foot =
            with(density) { (COVER_TOP + look.headerPicture - look.pictureCut(PictureEdge.HEADER, width) / 2).toPx() }
        derivedStateOf { view.scrolled() < foot }
    }
    return isOn
}

/** Whether the series has all of the status bar over it, so its signs may go by its banner. */
@Composable
internal fun hasClock(isPane: Boolean): Boolean = !isPane && LocalPaneWidth.current == null

/** 0 at the top of the list, 1 once its first line has begun to leave. */
private fun LazyListState.leftTop(density: Density): Float = if (firstVisibleItemIndex > 0) {
    1f
} else {
    (firstVisibleItemScrollOffset / with(density) { COVER_TOP.toPx() }).coerceAtMost(1f)
}

/**
 * As wide as the series beside its chapters, [Mihon's own][tachiyomi.presentation.core.components.TwoPanelBox] measure.
 * The page knows it only as high as the status bar, so the chapters stay where they are when it comes.
 */
@Composable
fun overPane(): Modifier {
    val top = clockHeight()
    val sides = paneSides()
    return Modifier
        .layout { measurable, constraints ->
            val width = sides.width(this, constraints.maxWidth)
            val bar = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(constraints.maxWidth, minOf(bar.height, top.roundToPx())) { bar.placeRelative(0, 0) }
        }
        .consumeWindowInsets(WindowInsets.systemBars.only(WindowInsetsSides.End))
}

/** The rest of the width, no higher to the page either. */
@Composable
private fun Modifier.besidePane(): Modifier {
    val top = clockHeight()
    val sides = paneSides()
    return layout { measurable, constraints ->
        val start = sides.width(this, constraints.maxWidth)
        val rest = constraints.maxWidth - start
        val veil = measurable.measure(constraints.copy(minWidth = rest, maxWidth = rest))
        layout(constraints.maxWidth, minOf(veil.height, top.roundToPx())) { veil.placeRelative(start, 0) }
    }
}

private class PaneSides(private val start: Dp, private val end: Dp) {
    fun width(density: Density, window: Int): Int = with(density) {
        start.roundToPx() + ((window - start.roundToPx() - end.roundToPx()) / 2).coerceAtMost(PANE_MOST.roundToPx())
    }
}

@Composable
private fun paneSides(): PaneSides {
    val sides = WindowInsets.systemBars.asPaddingValues()
    val direction = LocalLayoutDirection.current
    return PaneSides(sides.calculateStartPadding(direction), sides.calculateEndPadding(direction))
}

/** "63 of 120" */
@Composable
internal fun readOf(story: Story): String {
    val chapters = story.state.counted()
    return stringResource(MR.strings.neiro_uploads_coverage, chapters.count { it.read }, chapters.size)
}

/**
 * What can be done with the series, all but what the page itself has: reading, the library and downloads at its foot,
 * the links under the description, and related series where they are [beside] the chapters or over them.
 */
@Composable
private fun menu(story: Story, beside: Boolean): List<AppBar.OverflowAction> {
    val actions = story.actions
    return listOfNotNull(
        AppBar.OverflowAction(
            title = stringResource(MR.strings.manga_tracking_tab),
            icon = MaterialSymbols.Rounded.Sync,
            onClick = actions.onTracking,
        ),
        actions.onWebView?.let {
            AppBar.OverflowAction(
                stringResource(MR.strings.action_open_in_web_view),
                MaterialSymbols.Rounded.Public,
                it,
            )
        },
    ) + neiroMangaOverflowActions(story.state, hasRelated = story.showsRelated(beside)) + listOfNotNull(
        actions.onCategories?.let {
            AppBar.OverflowAction(
                stringResource(MR.strings.action_edit_categories),
                MaterialSymbols.AutoMirroredRounded.Label,
                it,
            )
        },
        actions.onMigrate?.let {
            AppBar.OverflowAction(stringResource(MR.strings.action_migrate), MaterialSymbols.Rounded.SwapCalls, it)
        },
        AppBar.OverflowAction(
            title = stringResource(MR.strings.action_notes),
            icon = MaterialSymbols.Rounded.EditNote,
            onClick = actions.onNotes,
        ),
        actions.onShare?.let {
            AppBar.OverflowAction(stringResource(MR.strings.action_share), MaterialSymbols.Rounded.Share, it)
        },
        AppBar.OverflowAction(
            title = stringResource(MR.strings.action_webview_refresh),
            icon = MaterialSymbols.Rounded.Refresh,
            onClick = actions.onRefresh,
        ),
        actions.onInterval?.let {
            AppBar.OverflowAction(
                stringResource(MR.strings.neiro_story_interval),
                MaterialSymbols.Rounded.HourglassEmpty,
                it,
            )
        },
    )
}

/** What stays while the bar changes: the page's sheets. */
@Composable
private fun StorySheets(story: Story) {
    CoverLands(story.manga.id, story.view)
    if (story.view.aboutOpen) StoryAbout(story) { story.view.aboutOpen = false }
    if (story.view.groupsOpen) {
        val (state, actions) = story.sheet
        ChapterSheet(
            state,
            actions,
            onDismissRequest = story.view::closeGroups,
            sections = setOf(ChapterSheetSection.GROUPS),
            groupAt = story.view.groupsAt,
        )
    }
    RelatedTitlesSheetHost(story.manga, story.state.source, story.state.isRefreshingData, story.actions.onRefresh)
}

/** The height of the status bar, which the page's picture goes under. */
@Composable
fun clockHeight(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

/** The bar's height under the status bar, more where large text needs it. */
@Composable
private fun barHeight(): Dp {
    val type = MaterialTheme.typography
    val lines = with(LocalDensity.current) { type.titleMedium.lineHeight.toDp() + type.bodySmall.lineHeight.toDp() }
    return maxOf(BAR, lines + 8.dp)
}

private val BAR = 64.dp
private val MENU = 48.dp

/** From the side of the screen to the menu, in the bar as in the header. */
internal val MENU_SIDE = 8.dp

/** As TwoPanelBox has it. */
private val PANE_MOST = 450.dp

/** How far a cover on the page is under the status bar. */
internal val COVER_TOP = 8.dp

/** A black ground on a banner is a shade darker than the rest of it, not a bar. */
private const val ON_BANNER = 0.85f
private const val BAR_MS = 150
