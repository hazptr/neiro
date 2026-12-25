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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import eu.kanade.core.preference.PreferenceMutableState
import eu.kanade.tachiyomi.ui.library.LibraryItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.home.HomePreferences
import neiro.home.LocalBeside
import neiro.story.Word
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
        if (narrowed) {
            val sizes = HashMap<Category, State<Int>>()
            val listed: (Category) -> Int? = { view ->
                sizes.getOrPut(view) { derivedStateOf { getItemsForCategory(view).size } }.value
            }
            listed
        } else {
            getItemCountForCategory
        }
    }

    LibraryListed.Publish(narrowed, count)

    val header = remember { HeaderScroll() }
    val searching = !searchQuery.isNullOrEmpty()
    val selecting = selection.isNotEmpty()

    CompositionLocalProvider(LocalLibraryNarrowed provides narrowed) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                )
                .nestedScroll(header.connection),
        ) {
            val pages = rememberSwipePages()
            val gridState = pages.page.gridState
            val listState = pages.page.listState
            val displayMode by remember { getDisplayMode(currentPage) }
            val isList = displayMode == LibraryDisplayMode.List
            // How far the list's top is from where it starts
            val scrolled = {
                if (isList) {
                    listState.layoutInfo.visibleItemsInfo.firstOrNull()?.run { if (index == 0) -offset else FAR_DOWN }
                } else {
                    gridState.layoutInfo.visibleItemsInfo.firstOrNull()?.run { if (index == 0) -offset.y else FAR_DOWN }
                } ?: 0
            }
            val scope = rememberCoroutineScope()
            val items = getItemsForCategory(view)
            val rows = remember(isList, pages.page) { TrayRows.of(if (isList) listState else gridState) }
            val tray = rememberLibraryTray(
                above = { if (header.isFixed) 0 else header.height },
                onAbove = { scope.launch { header.hide() } },
                onOpenSeries = onClickManga,
            )
            tray.Closing(selecting, searchQuery, hasActiveFilters) { tray.close(rows, items) }
            // Beside the list a series opens as its page
            if (LocalBeside.current == null) tray.OpensFirst(rows, items, LibraryGrid.of(displayMode).after)
            var isRefreshing by remember(view.id) { mutableStateOf(false) }
            // As high as it was, until it is measured again
            var headerHeight by rememberSaveable { mutableIntStateOf(0) }
            val listTop = if (headerHeight == 0) top + USUAL_HEADER else with(density) { headerHeight.toDp() }
            // Turned on its side, a phone has no place for it to stay
            val isLow = LocalConfiguration.current.screenHeightDp < LOW_SCREEN
            val staysFixed = (searching && !isLow) || selecting
            LaunchedEffect(rows, staysFixed) {
                header.isFixed = staysFixed
                snapshotFlow { rows.isScrolling }.collect { if (!it) header.rest() }
            }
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
                indicatorPadding = PaddingValues(top = listTop),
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
                                    EmptyView(searchQuery, hasActiveFilters, inAll)
                                },
                                after = if (searching) ({ SearchSources(onGlobalSearchClicked) }) else null,
                                onOpenPage = onClickManga,
                                onToggle = { onToggleSelection(pageView, it) },
                                onHold = { onToggleRangeSelection(pageView, it) },
                                // Where the series stands, not Mihon's first unread chapter
                                hasContinue = onContinueReadingClicked != null,
                                shift = { pages.shift(page) },
                                covered = {
                                    val shown = header.height + header.offset(scrolled()).roundToInt()
                                    shown + with(density) { top.roundToPx() }
                                },
                                tray = tray.takeIf { pageView == view && page === pages.page },
                            )
                        }
                    }
                }
                // Under the refresh indicator, which comes after the content
                StatusBarScrim(top)
            }
            LibraryHeader(
                tree = tree,
                shown = view,
                listed = items.size,
                count = count,
                pages = pages,
                selecting = selecting,
                modifier = Modifier
                    // It goes behind the clock's strip, not under the clock
                    .padding(top = top)
                    .clipToBounds()
                    .onSizeChanged {
                        headerHeight = it.height + with(density) { top.roundToPx() }
                        header.height = it.height
                    }
                    .offset { IntOffset(0, header.offset(scrolled()).roundToInt()) }
                    .background(MaterialTheme.colorScheme.background)
                    // Taps between its parts don't go to the covers under it
                    .pointerInput(Unit) {},
            )
        }
    }
    return true
}

/** The header's height before it has been measured: the field and the words. */
private val USUAL_HEADER = 120.dp
private const val LOW_SCREEN = 480
private const val FAR_DOWN = Int.MAX_VALUE

@Composable
private fun SearchSources(onClick: () -> Unit) = Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
    Word(stringResource(MR.strings.neiro_library_search_sources), onClick, Modifier.padding(vertical = 8.dp))
}

/** Fades the list out before the status bar, so covers don't clash with its icons. */
@Composable
private fun StatusBarScrim(top: Dp) {
    val scrim = MaterialTheme.colorScheme.background
    Box(
        Modifier
            .fillMaxWidth()
            .height(top + 16.dp)
            .background(
                Brush.verticalGradient(
                    top / (top + 16.dp) to scrim,
                    1f to Color.Transparent,
                ),
            ),
    )
}

@Composable
private fun EmptyView(searchQuery: String?, hasActiveFilters: Boolean, inAll: Int) {
    val msg = when {
        !searchQuery.isNullOrEmpty() -> MR.strings.no_results_found
        hasActiveFilters -> MR.strings.error_no_match
        else -> MR.strings.information_no_manga_category
    }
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
        EmptyScreen(stringRes = msg, modifier = Modifier.heightIn(max = 320.dp))
    }
}
