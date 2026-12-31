package neiro.library

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.core.preference.PreferenceMutableState
import eu.kanade.tachiyomi.ui.library.LibraryItem
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.home.HomePreferences
import neiro.home.LocalBeside
import neiro.look.BarScroll
import neiro.look.LocalBarScroll
import neiro.look.ShowOn
import neiro.look.Word
import neiro.look.goesUp
import neiro.setup.emptyLibraryActions
import neiro.tray.TrayRows
import neiro.tray.rememberLibraryTray
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.model.sort
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/**
 * The library: one list of the view shown ([categories] are the views, [currentPage] the one shown)
 * under the search field and the views as words ([LibraryHeader]), which go as the list scrolls down and come back as it
 * scrolls up; a swipe, when it is on, brings the next in ([SwipePages]). Returns true, so
 * Mihon's pages after the call stay unused.
 */
@Composable
fun libraryViewContent(
    categories: List<Category>,
    searchQuery: String?,
    selection: Set<Long>,
    contentPadding: PaddingValues,
    currentPage: Int,
    hasActiveFilters: Boolean,
    onClickManga: (Long) -> Unit,
    onContinueReadingClicked: ((LibraryManga) -> Unit)?,
    onToggleSelection: (Category, LibraryManga) -> Unit,
    onToggleRangeSelection: (Category, LibraryManga) -> Unit,
    onRefresh: suspend () -> Boolean,
    onGlobalSearchClicked: () -> Unit,
    getItemCountForCategory: (Category) -> Int?,
    getDisplayMode: (Int) -> PreferenceMutableState<LibraryDisplayMode>,
    getColumnsForOrientation: (Boolean) -> PreferenceMutableState<Int>,
    getItemsForCategory: (Category) -> List<LibraryItem>,
    isLibraryEmpty: Boolean,
): Boolean {
    if (categories.isEmpty()) return true
    val libraryViews = remember { LibraryViews.instance }
    // The view picked, at once: [currentPage] follows it only when the library's state has been worked out again
    val selected by libraryViews.selected.collectAsStateWithLifecycle()
    val view = remember(categories, currentPage, selected, libraryViews.selected.value) {
        categories.firstOrNull { it.id == libraryViews.selected.value }
            ?: categories.getOrElse(currentPage) { categories.first() }
    }
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val top = contentPadding.calculateTopPadding()
    val nesting by libraryViews.nesting.collectAsStateWithLifecycle()
    val withoutTile by remember { libraryViews.withoutTile }
        .collectAsStateWithLifecycle(remember { libraryViews.withoutTileNow })
    val tree = remember(categories, nesting, withoutTile, view.id) {
        LibraryViews.tiles(LibraryViews.tree(categories, nesting), withoutTile, view.id)
    }
    val swipe by remember { HomePreferences.instance.librarySwipeViews }.collectAsState()
    val context = LocalContext.current
    val viewLocks = remember { context.metroGraph<ViewLocksGraph>().viewLocks }
    // While a search or filter narrows the list, views count what it lists
    val narrowed = !searchQuery.isNullOrEmpty() || hasActiveFilters
    // Each view's listed count, worked out again only when the library's state changes
    val count: (Category) -> Int? = remember(narrowed, getItemsForCategory, getItemCountForCategory) {
        { view -> getItemCountForCategory(view) ?: if (narrowed) getItemsForCategory(view).size else null }
    }

    LibraryListed.Publish(narrowed, count)

    val bars = LocalBarScroll.current ?: remember { BarScroll() }
    val searching = !searchQuery.isNullOrEmpty()
    val selecting = selection.isNotEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = contentPadding.calculateStartPadding(layoutDirection),
                end = contentPadding.calculateEndPadding(layoutDirection),
            ),
    ) {
        val pages = rememberSwipePages()
        val gridState = pages.page.gridState
        val listState = pages.page.listState
        val displayMode by remember { getDisplayMode(currentPage) }
        val isList = displayMode == LibraryDisplayMode.List
        val scope = rememberCoroutineScope()
        // That function stays the same one as the library changes, so what it reads has to be followed
        val items by remember(getItemsForCategory, view) { derivedStateOf { getItemsForCategory(view) } }
        val rows = remember(isList, pages.page) { TrayRows.of(if (isList) listState else gridState) }
        val tray = rememberLibraryTray(
            above = { if (bars.isFixed) 0 else bars.height },
            onAbove = { scope.launch { bars.hide() } },
            onOpenSeries = onClickManga,
        )
        metroViewModel<LibraryViewModel>().heldOrder.Follow(tray)
        LaunchedEffect(tray, items) { tray.keepTo(items) }
        tray.Closing(selecting, searchQuery, hasActiveFilters) { tray.close(rows, items) }
        // Beside the list a series opens as its page
        if (LocalBeside.current == null) {
            val home = HomePreferences.instance
            val gap = LibraryGrid.of(displayMode).after
            tray.OpensFirst(rows, items, gap, isKnown = home.libraryOpened, opensPage = home.libraryCoverToPage)
        }
        var isRefreshing by remember(view.id) { mutableStateOf(false) }
        // As high as it was, until it is measured again
        var headerHeight by rememberSaveable { mutableIntStateOf(0) }
        var searchHeight by rememberSaveable { mutableIntStateOf(0) }
        val listTop = if (headerHeight == 0) top + USUAL_HEADER else with(density) { headerHeight.toDp() }
        // Turned on its side, a phone has no place for it to stay
        val isLow = LocalConfiguration.current.screenHeightDp < LOW_SCREEN
        bars.Stay(searching && !isLow)
        bars.ShowOn(view.id, view.sort, hasActiveFilters)
        // They come with the view a swipe brings
        SideEffect { bars.brought = { pages.part } }
        PullRefresh(
            refreshing = isRefreshing,
            enabled = !selecting,
            onRefresh = {
                scope.launch {
                    if (!onRefresh()) return@launch
                    // Fake refresh status but hide it after a second as it's a long running task
                    isRefreshing = true
                    delay(1.seconds)
                    isRefreshing = false
                }
            },
            // Under the field, as in Browse
            indicatorPadding = PaddingValues(top = top + with(density) { searchHeight.toDp() }),
        ) {
            val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            val columns by remember(isLandscape) { getColumnsForOrientation(isLandscape) }
            val bottom = contentPadding.calculateBottomPadding()
            val swipeModifier = Modifier.swipeViews(
                enabled = swipe && !selecting,
                pages = pages,
                neighbour = { LibraryViews.neighbour(tree, view.id, it, viewLocks.current::isClosed) },
                onSelect = libraryViews::select,
            )
            Box(swipeModifier) {
                listOfNotNull(pages.page, pages.incoming).forEach { page ->
                    key(page.id) {
                        val pageView = if (page === pages.incoming) {
                            categories.firstOrNull { it.id == pages.incomingView } ?: view
                        } else {
                            view
                        }
                        LibraryViewList(
                            viewId = pageView.id,
                            items = getItemsForCategory(pageView),
                            sort = pageView.sort.type,
                            displayMode = displayMode,
                            columns = columns,
                            contentPadding = PaddingValues(top = listTop, bottom = bottom),
                            search = searchQuery,
                            selection = selection,
                            gridState = page.gridState,
                            listState = page.listState,
                            empty = {
                                // Matches in other views while this one has none: a way over to All
                                val inAll = if (!searching || pageView.id == LibraryViews.ALL_ID) {
                                    0
                                } else {
                                    getItemsForCategory(categories.first()).size
                                }
                                EmptyView(searchQuery, hasActiveFilters, inAll, isLibraryEmpty)
                            },
                            after = if (searching) ({ SearchSources(onGlobalSearchClicked) }) else null,
                            onOpenPage = onClickManga,
                            onToggle = { onToggleSelection(pageView, it) },
                            onHold = { onToggleRangeSelection(pageView, it) },
                            // Where the series stands, not Mihon's first unread chapter
                            hasContinue = onContinueReadingClicked != null,
                            shift = { pages.shift(page) },
                            covered = {
                                bars.height - bars.headerGone().roundToInt() + with(density) { top.roundToPx() }
                            },
                            tray = tray.takeIf { pageView == view && page === pages.page },
                        )
                    }
                }
            }
            // In here, so the pull's sign comes over it
            LibraryHeader(
                tree = tree,
                shown = view,
                listed = items.size,
                count = count,
                pages = pages,
                selecting = selecting,
                searchHeight = searchHeight,
                onSearchHeight = { searchHeight = it },
                modifier = Modifier
                    .onSizeChanged { headerHeight = it.height }
                    .goesUp(bars, top)
                    .background(MaterialTheme.colorScheme.background)
                    // Taps between its parts don't go to the covers under it
                    .pointerInput(Unit) {}
                    .padding(top = top),
            )
        }
    }
    return true
}

/** The header's height before it has been measured: the field and the words. */
private val USUAL_HEADER = 120.dp
private const val LOW_SCREEN = 480

@Composable
private fun SearchSources(onClick: () -> Unit) = Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Word(stringResource(MR.strings.neiro_library_search_sources), onClick, Modifier.padding(vertical = 8.dp))
}

@Composable
private fun EmptyView(searchQuery: String?, hasActiveFilters: Boolean, inAll: Int, isLibraryEmpty: Boolean) {
    val msg = when {
        !searchQuery.isNullOrEmpty() -> MR.strings.no_results_found
        hasActiveFilters -> MR.strings.error_no_match
        isLibraryEmpty -> MR.strings.information_empty_library
        else -> MR.strings.information_no_manga_category
    }
    val offersMore = msg == MR.strings.information_empty_library
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (inAll > 0) {
            TextButton(onClick = { LibraryViews.instance.select(LibraryViews.ALL_ID) }) {
                Text(stringResource(MR.strings.neiro_library_in_all, inAll))
            }
        }
        // Inside the list, so a bounded height for its own scrolling
        EmptyScreen(
            stringRes = msg,
            modifier = Modifier.heightIn(max = if (offersMore) 380.dp else 320.dp),
            actions = if (offersMore) emptyLibraryActions() else null,
        )
    }
}
