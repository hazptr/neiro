package neiro.story

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.UpIcon
import eu.kanade.tachiyomi.util.system.openInBrowser
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Label
import mihon.icons.materialsymbols.rounded.EditNote
import mihon.icons.materialsymbols.rounded.HourglassEmpty
import mihon.icons.materialsymbols.rounded.Link
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Share
import mihon.icons.materialsymbols.rounded.SwapCalls
import mihon.icons.materialsymbols.rounded.Sync
import neiro.chapters.ChapterSheet
import neiro.chapters.ChapterSheetSection
import neiro.home.ClockVeil
import neiro.look.CoverLands
import neiro.look.appLook
import neiro.look.lookColors
import neiro.preview.shownLinks
import neiro.related.RelatedTitlesSheetHost
import neiro.related.neiroMangaOverflowActions
import neiro.ui.RefreshLine
import neiro.ui.scrollToTopOnTap
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

/**
 * The page's top: Back and the menu, over the picture, and the name with how far it is read once that has scrolled
 * under. [solid] from the start where no picture is under it. False while selecting, when Mihon's toolbar shows.
 */
@Composable
fun StoryBar(story: Story, solid: Boolean, modifier: Modifier = Modifier): Boolean {
    StorySheets(story)
    if (story.state.isAnySelected) return false
    val view = story.view
    val list = view.list ?: return false
    val top = clockHeight()
    val foot = with(LocalDensity.current) { (top + BAR).toPx() }
    SideEffect { view.barHeight = foot.roundToInt() }
    // 0 over the picture, 1 once its foot has come up to the bar's
    val covered by remember(solid, view, foot) {
        derivedStateOf {
            if (solid) return@derivedStateOf 1f
            // Not known yet after a turn of the screen in the middle of the list
            if (view.frame.isEmpty) return@derivedStateOf if (view.scrolled() == Float.MAX_VALUE) 1f else 0f
            val left = view.frame.bottom - view.scrolled() - foot
            // A low picture is nearly under it from the start
            (1f - left / foot.coerceAtMost(view.frame.bottom - foot).coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
    }
    val isCovered by remember(solid, view, foot) { derivedStateOf { covered > 0.9f } }
    val ground = lookColors.bg
    if (!solid) ClockVeil(top, ground, view::scrolled) { view.frame.bottom }
    // Whole before the name comes, which would stand on what goes under it
    Box(modifier.drawBehind { drawRect(ground, alpha = (covered / 0.6f).coerceAtMost(1f)) }) {
        Row(
            modifier = Modifier
                .then(if (isCovered) scrollToTopOnTap(list) else Modifier)
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                .height(BAR)
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val solidGround = Modifier.clip(MaterialTheme.shapes.medium).background(ground)
            Box(solidGround) { IconButton(onClick = story.actions.onBack) { UpIcon() } }
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
                    .graphicsLayer { alpha = ((covered - 0.6f) / 0.4f).coerceIn(0f, 1f) }
                    .then(if (isCovered) Modifier else Modifier.clearAndSetSemantics {}),
            ) {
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
            Box(solidGround) { AppBarActions(menu(story)) }
        }
        // At the bar's foot, or the screen's top while the picture is there
        RefreshLine(
            story.state.isRefreshingData,
            Modifier.align(if (isCovered) Alignment.BottomCenter else Alignment.TopCenter),
        )
    }
    return true
}

/** "63 of 120" */
@Composable
internal fun readOf(story: Story): String {
    val (read, all) = remember(story.state.chapters, story.state.listed) {
        val shown = story.state.chapters.filterNot { it.id in story.state.listed.hidden }
        shown.count { it.chapter.read } to shown.size
    }
    return stringResource(MR.strings.neiro_uploads_coverage, read, all)
}

/** What can be done with the series, all but reading, the library and downloads, which stand at the foot. */
@Composable
private fun menu(story: Story): List<AppBar.OverflowAction> {
    val actions = story.actions
    val context = LocalContext.current
    val links = remember(story.manga.externalLinks) { story.manga.shownLinks.take(LINKS) }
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
    ) + links.map {
        AppBar.OverflowAction(it.label, MaterialSymbols.Rounded.Link, { context.openInBrowser(it.url) })
    } + neiroMangaOverflowActions(story.state) + listOfNotNull(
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

/** The bar's height under the status bar. */
internal val BAR = 64.dp

/** How many of the source's links the menu takes; About has them all. */
private const val LINKS = 4
