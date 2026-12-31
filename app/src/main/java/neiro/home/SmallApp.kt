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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import mihon.core.metro.metroGraph
import neiro.discover.TryNextSeries
import neiro.library.LibraryHeader
import neiro.library.LibraryViewList
import neiro.library.LibraryViews
import neiro.library.LocalViewsAtSide
import neiro.library.rememberSideTree
import neiro.library.rememberSwipePages
import neiro.look.LocalPaneWidth
import neiro.look.LookBar
import neiro.look.PictureEdge
import neiro.look.PlaceWord
import neiro.look.PlaceWords
import neiro.look.Widths
import neiro.look.appLook
import neiro.look.lookColors
import neiro.setup.SetupPage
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

/** Null until both are read. */
@Composable
internal fun rememberSmallAppContent(): SmallAppContent? {
    val context = LocalContext.current
    val home by context.metroGraph<HomeUiGraph>().homeData.content.collectAsStateWithLifecycle()
    val model = metroViewModel<LibraryViewModel>()
    val library by model.state.collectAsStateWithLifecycle()
    return home?.takeUnless { library.isLoading }?.let { SmallAppContent(it.reading, library, model) }
}

/**
 * The app at [page], Home or the library, with these [tabs], drawn from its own parts as in a window [width] wide and
 * made smaller to fit; for looking at only. Home with nothing on it says nothing, so then it is the library, and without
 * one the first screen's picture. [isAtSide]: the tabs, where there is the room.
 */
@Composable
internal fun SmallApp(
    content: SmallAppContent,
    page: TopLevelRoute,
    tabs: List<TopLevelRoute>,
    isAtSide: Boolean,
    width: Dp,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.clearAndSetSemantics {}) {
        // No room while the window changes; at a density of 0 the grid can't be measured
        if (maxWidth < 16.dp) return@BoxWithConstraints
        val isLandscape = maxWidth > maxHeight
        val usual = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(usual.density * (maxWidth / width), usual.fontScale),
            LocalPaneWidth provides width,
        ) {
            Surface(Modifier.fillMaxSize()) {
                val isEmpty = content.library.isLibraryEmpty && content.reading.isEmpty()
                val isHome = page == HomeRoute && HomeRoute in tabs && content.reading.isNotEmpty()
                val place = if (isHome || isEmpty) HomeRoute else TopLevelRoute.Library
                Places(tabs, place, isAtSide, isWide = width >= Widths.WIDE) {
                    when {
                        isHome -> SmallHome(content.reading, bar = if (width >= Widths.WIDE && isAtSide) 0.dp else BAR)
                        isEmpty -> SmallStart()
                        else -> SmallLibrary(content.library, content.model, isLandscape)
                    }
                }
            }
        }
    }
}

/** The [page] of [place] with the [tabs]. */
@Composable
private fun Places(
    tabs: List<TopLevelRoute>,
    place: TopLevelRoute,
    isAtSide: Boolean,
    isWide: Boolean,
    page: @Composable () -> Unit,
) {
    val preferences = HomePreferences.instance
    val size by preferences.tabBarSize.collectAsState()
    val named by preferences.tabBarLabels.collectAsState()
    val bar =
        LookBar(tabs, HomeTabs::title, tabs.indexOf(place).coerceAtLeast(0), {
            null
        }, { null }, barMetrics(size), named, {}, { null })
    if (isWide && isAtSide) {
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
private fun SmallHome(reading: List<HomeSeries>, bar: Dp) = BoxWithConstraints {
    val isWide = maxWidth >= Widths.WIDE
    val words = rememberHomeWords()
    val pager = rememberPagerState { reading.size }
    val actions = remember { HomeActions({ _, _ -> }, {}, {}, {}, {}, {}) }
    val height = maxHeight - bar
    Box(Modifier.fillMaxSize().onPlaced { words.page = it }) {
        CompositionLocalProvider(LocalHomeWords provides words) {
            if (isWide) {
                val tray = rememberTryNextTray(emptyList(), words.scroll, 0.dp) {}
                val under = rememberUnder()
                // As far as it goes, not squeezed into the window
                Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true)) {
                    HomeWordsSlot(Modifier)
                    SideBySide(
                        reading, under?.first, under?.second, height, 0.dp, words.scroll, tray, actions,
                        TryNextActions({}, {}, {}, {}),
                    )
                }
                BarGround(bar, words.scroll)
            } else {
                Hero(reading, pager, height, top = 0.dp, actions, next = null) {}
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

/** What a wide Home has under its row, both at once and a frame after it: there is a lot of it. */
@Composable
private fun rememberUnder(): Pair<List<NewSeries>, List<TryNextSeries>>? {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<HomeUiGraph>() }
    var isRowDrawn by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        isRowDrawn = true
    }
    if (!isRowDrawn) return null
    val new by graph.homeData.alsoNew.collectAsStateWithLifecycle()
    val tryNext by graph.tryNext.row.collectAsStateWithLifecycle()
    return (new ?: return null) to (tryNext ?: return null)
}

/** Nothing read, no library: what the first screen shows. */
@Composable
private fun SmallStart() = Column(Modifier.padding(bottom = BAR)) {
    SetupPage(Modifier.weight(1f).fillMaxWidth().then(appLook.pictureEdge(PictureEdge.FOOT, 0f, lookColors.accent)))
    appLook.title(stringResource(MR.strings.app_name), Modifier.padding(appLook.margin), onOneLine = true)
}

@Composable
private fun SmallLibrary(state: LibraryViewModel.State, model: LibraryViewModel, isLandscape: Boolean) {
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
