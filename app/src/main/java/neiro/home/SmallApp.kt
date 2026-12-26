package neiro.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import neiro.library.LibraryHeader
import neiro.library.LibraryViewList
import neiro.library.LibraryViews
import neiro.library.LocalViewsAtSide
import neiro.library.rememberSideTree
import neiro.library.rememberSwipePages
import neiro.look.LocalPaneWidth
import neiro.look.LookBar
import neiro.look.PlaceWord
import neiro.look.PlaceWords
import neiro.look.Widths
import tachiyomi.domain.library.model.sort
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** What a [SmallApp] shows of the user's: what they are [reading], and their library, kept by its own screen's [model]. */
internal class SmallAppContent(
    val reading: List<HomeSeries>,
    val library: LibraryViewModel.State,
    val model: LibraryViewModel,
)

/**
 * The app as it opens with [layout], drawn from its own parts as in a window [width] wide and made smaller to fit; for
 * looking at only. Home with nothing on it says nothing, so then it is the library.
 */
@Composable
internal fun SmallApp(content: SmallAppContent, layout: HomeLayout, width: Dp, modifier: Modifier) {
    BoxWithConstraints(modifier.clearAndSetSemantics {}) {
        // No room while the window changes; at a density of 0 the grid can't be measured
        if (maxWidth < 16.dp) return@BoxWithConstraints
        val usual = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(usual.density * (maxWidth / width), usual.fontScale),
            LocalPaneWidth provides width,
        ) {
            Surface(Modifier.fillMaxSize()) {
                val isHome = layout == HomeLayout.HOME_FIRST && content.reading.isNotEmpty()
                Places(layout, if (isHome) HomeRoute else TopLevelRoute.Library, width >= Widths.WIDE) {
                    if (isHome) SmallHome(content.reading) else SmallLibrary(content.library, content.model)
                }
            }
        }
    }
}

/** The [page] of [place] with the tabs of [layout]. */
@Composable
private fun Places(layout: HomeLayout, place: TopLevelRoute, isWide: Boolean, page: @Composable () -> Unit) {
    val preferences = HomePreferences.instance
    val tabs = remember(layout) { preferences.tabsOf(layout) }
    val size by preferences.tabBarSize.collectAsState()
    val named by preferences.tabBarLabels.collectAsState()
    val bar =
        LookBar(tabs, tabs.indexOf(place).coerceAtLeast(0), { null }, { null }, barMetrics(size), named, {}, { null })
    if (isWide && layout == HomeLayout.LIBRARY_FIRST) {
        val tree = rememberSideTree().takeIf { it.nodes.size != 1 }
        Row {
            SideBar(bar, tree, atTop = false, sideWidth(bar, tree != null), WindowInsets())
            CompositionLocalProvider(LocalViewsAtSide provides (tree != null), content = page)
        }
    } else {
        Box {
            page()
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .consumeWindowInsets(WindowInsets.navigationBars.union(WindowInsets.displayCutout)),
            ) { PlacedBar(bar, need = null, isWide) }
        }
    }
}

@Composable
private fun SmallHome(reading: List<HomeSeries>) = BoxWithConstraints {
    val isWide = maxWidth >= Widths.WIDE
    val words = rememberHomeWords()
    val pager = rememberPagerState { reading.size }
    val actions = remember { HomeActions({ _, _, _ -> }, {}, {}, {}, {}, {}) }
    val height = maxHeight - BAR
    Box(Modifier.fillMaxSize().onPlaced { words.page = it }) {
        CompositionLocalProvider(LocalHomeWords provides words) {
            if (isWide) {
                val tray = rememberTryNextTray(emptyList(), words.scroll, 0.dp) {}
                Column {
                    HomeWordsSlot(Modifier)
                    // Without what is to try next it ends with the row
                    SideBySide(
                        reading, null, null, height, 0.dp, words.scroll, tray, actions, TryNextActions({}, {}, {}, {}),
                    )
                }
            } else {
                Hero(reading, pager, height, under = null, top = 0.dp, actions) {}
            }
        }
        val titles =
            listOf(MR.strings.neiro_home_reading, MR.strings.neiro_home_word_new, MR.strings.label_recent_manga)
        PlaceWords(
            words = titles.map { PlaceWord(stringResource(it)) {} },
            selected = 0,
            place = { 0f },
            modifier = Modifier.offset { IntOffset(0, words.slot?.top ?: 0) },
        )
    }
}

@Composable
private fun SmallLibrary(state: LibraryViewModel.State, model: LibraryViewModel) {
    val view = state.activeCategory ?: return
    val items = remember(state, view) { state.getItemsForCategory(view) }
    val views = remember { LibraryViews.instance }
    val tree = remember(state, view) {
        LibraryViews.tiles(
            LibraryViews.tree(state.displayedCategories, views.nesting.value),
            views.withoutTileNow,
            view.id,
        )
    }
    val displayMode by remember { model.getDisplayMode() }
    val isLandscape = LocalConfiguration.current.run { screenWidthDp > screenHeightDp }
    val columns by remember(isLandscape) { model.getColumnsForOrientation(isLandscape) }
    Column {
        LibraryHeader(tree, view, items.size, state::getItemCountForCategory, rememberSwipePages(), selecting = false)
        LibraryViewList(
            viewId = view.id,
            items = items,
            sort = view.sort.type,
            displayMode = displayMode,
            columns = columns,
            contentPadding = PaddingValues(),
            search = null,
            selection = emptySet(),
            gridState = rememberLazyGridState(),
            listState = rememberLazyListState(),
            empty = {},
            after = null,
            onOpenPage = {},
            onToggle = {},
            onHold = {},
            hasContinue = state.showMangaContinueButton,
            shift = { 0f },
            covered = { 0 },
        )
    }
}

/** About what the tabs take at the foot. */
private val BAR = 76.dp
