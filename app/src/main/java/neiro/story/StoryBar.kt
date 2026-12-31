package neiro.story

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.UpIcon
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Label
import mihon.icons.materialsymbols.rounded.Edit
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
import neiro.look.barsStay
import neiro.look.lookColors
import neiro.look.turns
import neiro.look.windowWidth
import neiro.related.RelatedTitlesSheetHost
import neiro.related.neiroMangaOverflowActions
import neiro.ui.RefreshLine
import neiro.ui.scrollToTopOnTap
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The bar with Back, the series' name, how far it is read and the menu. It comes in once the header's own menu has left the
 * screen; until then only the clock gets a ground when something goes under it. [isPane]: it stands over the series alone,
 * which the chapters are beside, and comes when the header's menu is where its own will be. False while selecting, when
 * Mihon's toolbar shows.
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
    SideEffect {
        view.topBarHeight = with(density) { (top + high).roundToPx() }
        view.barHeight = if (isPane) 0 else view.topBarHeight
    }
    // Over the chapters it goes and comes with them, by its fade
    val bars = view.bars
    SideEffect { bars.height = with(density) { high.roundToPx() } }
    bars.Follow(list)
    bars.Settle(stays = isPane || isSelecting || barsStay())
    val isShown by remember(view, density, top, high, isPane) {
        // In one column the header's menu stands right under the clock
        val menuFoot = with(density) { (top + MENU).toPx() }
        val toBar = with(density) { (COVER_TOP - high / 2).toPx() }
        derivedStateOf { bars.isShown && view.scrolled() >= if (isPane) view.menuAt + toBar else menuFoot }
    }
    val isOnBanner = isClockOnBanner(view) && !isSelecting && !isShown
    SideEffect { view.isClockOnBanner = isOnBanner }
    val ground = lookColors.bg
    val onBanner = animateFloatAsState(if (isOnBanner) 1f else 0f, storyFade(BAR_MS), label = "clock")
    ClockVeil(top, Modifier.fillMaxWidth().underClock(top), { lerp(ground, Color.Black, onBanner.value) }) {
        // Whole when the cover comes under it
        fun under(way: Float) = (way / with(density) { COVER_TOP.toPx() }).coerceAtMost(1f)
        lerp(under(view.gone()), under(view.scrolled()) * ON_BANNER, onBanner.value)
    }
    if (isSelecting) return false

    val shown = animateFloatAsState(if (isShown) 1f else 0f, storyFade(BAR_MS), label = "bar")
    SideEffect { view.bar = shown }
    val isThere by remember(shown) { derivedStateOf { shown.value > 0f } }
    Box(modifier.then(if (isPane) overPane(story) else Modifier).fillMaxWidth().height(top + high).turns(false)) {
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
        .windowInsetsPadding(pageInsets().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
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

/** Whether the status bar's signs go by the banner: until the middle of its slanted or fading foot is up there. */
@Composable
private fun isClockOnBanner(view: StoryView): Boolean {
    if (view.banner == null || !hasClock() || clockHeight() == 0.dp) return false
    val look = appLook
    val density = LocalDensity.current
    val width = windowWidth()
    val isOn by remember(view, look, density, width) {
        val foot =
            with(density) { (COVER_TOP + look.headerPicture - look.pictureCut(PictureEdge.HEADER, width) / 2).toPx() }
        derivedStateOf { view.gone() < foot }
    }
    return isOn
}

/** Whether the page has all of the status bar over it, so its signs may go by its banner. */
@Composable
internal fun hasClock(): Boolean = LocalPaneWidth.current == null

/** [besideChapters] and [underClock]. */
@Composable
fun overPane(story: Story): Modifier = Modifier.underClock(clockHeight()).besideChapters(story.isAtEnd)

/** The page knows it only as high as the [clock], so what is under it stays where it is when it comes. */
internal fun Modifier.underClock(clock: Dp): Modifier = layout { measurable, constraints ->
    val bar = measurable.measure(constraints)
    layout(bar.width, minOf(bar.height, clock.roundToPx())) { bar.place(0, 0) }
}

/** "63 of 120" */
@Composable
internal fun readOf(story: Story): String =
    stringResource(MR.strings.neiro_uploads_coverage, story.work.read, story.work.count)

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
        actions.onEdit?.let {
            AppBar.OverflowAction(stringResource(MR.strings.neiro_edit_details), MaterialSymbols.Rounded.Edit, it)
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
internal val MENU = 48.dp

/** From the side of the screen to the menu, in the bar as in the header. */
internal val MENU_SIDE = 8.dp

/** How far a cover on the page is under the status bar. */
internal val COVER_TOP = 8.dp

/** A black ground on a banner is a shade darker than the rest of it, not a bar. */
private const val ON_BANNER = 0.85f
internal const val BAR_MS = 150
