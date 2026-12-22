package neiro.library

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.core.preference.PreferenceMutableState
import eu.kanade.tachiyomi.ui.library.LibraryItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.home.HomePreferences
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.PullRefresh
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.collectAsState
import kotlin.time.Duration.Companion.seconds

/**
 * The library in Neiro's layout: one list of the view shown ([categories] are the views, [currentPage] the one shown),
 * the view strip at its top ([LibraryViewHeader]); a swipe, when it is on, brings the next in ([SwipePages]). Once the strip has scrolled away, a pill
 * at the top shows the view and goes back to it. Draws it and returns true, or returns false, drawing nothing, for the
 * classic library's categories.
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
    if (categories.firstOrNull()?.id != LibraryViews.ALL_ID) return false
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
    val hosted = LocalLibraryControlsHosted.current
    // With the rail, the views, Search and Continue reading are in the rail; a fixed header tops the list
    val rail = LocalLibraryRail.current
    // The controls the library draws itself, without the floating tab bar, which the list clears
    var ownControlsHeight by remember { mutableIntStateOf(0) }
    // On phones set to it, the search field sits at the top, above the strip
    val topSearch = !rail && searchOnTop()
    val actions = LibraryChrome.actions
    val topScroll = remember(density) { TopSearchScroll(with(density) { TOP_SEARCH_TURN.toPx() }) }
    var topSearchHeight by remember { mutableIntStateOf(0) }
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

    CompositionLocalProvider(LocalLibraryNarrowed provides narrowed) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                )
                .then(if (topSearch) Modifier.nestedScroll(topScroll.connection) else Modifier),
        ) {
            val pages = rememberSwipePages()
            val gridState = pages.page.gridState
            val listState = pages.page.listState
            val displayMode by remember { getDisplayMode(currentPage) }
            val isList = displayMode == LibraryDisplayMode.List
            val stripGone by remember(isList, pages.page) {
                derivedStateOf {
                    (if (isList) listState.firstVisibleItemIndex else gridState.firstVisibleItemIndex) > 0
                }
            }
            val scope = rememberCoroutineScope()
            var isRefreshing by remember(view.id) { mutableStateOf(false) }
            var railHeaderHeight by remember { mutableIntStateOf(0) }
            // Before the header is measured, its usual height (one row of pills), so the grid doesn't jump
            val listTop = when {
                rail && railHeaderHeight == 0 -> top + 60.dp
                rail -> with(density) { railHeaderHeight.toDp() }
                // Gone in selection mode, where Mihon's selection bar takes about its place
                !topSearch || actions == null -> top
                topSearchHeight == 0 -> top + TOP_SEARCH_SPACE
                else -> top + with(density) { topSearchHeight.toDp() }
            }
            PullRefresh(
                refreshing = isRefreshing,
                enabled = selection.isEmpty(),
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
                val bottom = contentPadding.calculateBottomPadding() + with(density) { ownControlsHeight.toDp() }
                val swipeModifier = Modifier.swipeViews(
                    enabled = swipe && selection.isEmpty(),
                    pages = pages,
                    stripInSight = {
                        if (isList) !listState.canScrollBackward else !gridState.canScrollBackward
                    },
                    samePills = { id ->
                        tree.any { node ->
                            val ids = node.children.map { it.id } + node.view.id
                            id in ids && view.id in ids
                        }
                    },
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
                                displayMode = displayMode,
                                columns = columns,
                                contentPadding = PaddingValues(top = listTop, bottom = bottom),
                                selection = selection,
                                searchQuery = searchQuery,
                                gridState = page.gridState,
                                listState = page.listState,
                                header = { modifier ->
                                    if (!rail) {
                                        LibraryViewHeader(
                                            tree = tree,
                                            shown = pageView,
                                            count = count,
                                            places = pages.strips,
                                            modifier = modifier,
                                            stripModifier = Modifier.graphicsLayer { pages.placeStrip(this, page) },
                                            pillsModifier = Modifier.graphicsLayer { pages.placePills(this, page) },
                                            leads = { pages.leads(page) },
                                        )
                                    }
                                },
                                empty = {
                                    // Matches in other views while this one has none: a way over to All
                                    val inAll =
                                        if (searchQuery.isNullOrEmpty() || pageView.id == LibraryViews.ALL_ID) {
                                            0
                                        } else {
                                            getItemsForCategory(categories.first()).size
                                        }
                                    EmptyView(searchQuery, hasActiveFilters, inAll)
                                },
                                onClick = { manga ->
                                    if (selection.isNotEmpty()) {
                                        onToggleSelection(pageView, manga)
                                    } else {
                                        onClickManga(manga.manga.id)
                                    }
                                },
                                onLongClick = { onToggleRangeSelection(pageView, it) },
                                onClickContinueReading = onContinueReadingClicked,
                                onGlobalSearchClicked = onGlobalSearchClicked,
                                shift = { pages.shift(page) },
                            )
                        }
                    }
                }
                // Under the refresh indicator, which comes after the content
                if (!rail) StatusBarScrim(top)
            }
            if (rail) {
                LibraryRailHeader(
                    tree = tree,
                    shown = view,
                    count = count,
                    modifier = Modifier
                        .onSizeChanged { railHeaderHeight = it.height }
                        .background(MaterialTheme.colorScheme.background)
                        .padding(top = top),
                )
                return@Box
            }
            val topSearchShown = topSearch && actions != null &&
                topScroll.shown(searchOpen = actions.query != null, stripGone = stripGone)
            // Read where it's drawn, so the animation doesn't recompose the library
            val topSearchShift = animateFloatAsState(if (topSearchShown) 1f else 0f, label = "topSearch")
            val topSearchPresent by remember { derivedStateOf { topSearchShift.value > 0f } }
            if (topSearch && actions != null && topSearchPresent) {
                LibraryTopSearch(
                    actions = actions,
                    modifier = Modifier
                        // Its height under the status bar, the gap above it included
                        .onSizeChanged { topSearchHeight = it.height - with(density) { top.roundToPx() } }
                        .graphicsLayer {
                            translationY = -size.height * (1f - topSearchShift.value)
                            alpha = topSearchShift.value
                        }
                        .padding(top = top + 8.dp, start = 12.dp, end = 12.dp),
                )
            }
            AnimatedVisibility(
                // Not over the strip a swipe brings in
                visible = stripGone && pages.incoming == null,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    // Below the search field while it's at the top
                    .graphicsLayer { if (topSearch) translationY = topSearchHeight * topSearchShift.value }
                    .padding(top = top + 8.dp, start = 16.dp, end = 16.dp),
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
            ) {
                ScrolledViewPill(
                    name = viewName(view),
                    look = rememberViewLooks()(view),
                    count = count(view),
                    onClick = {
                        scope.launch {
                            if (isList) listState.animateScrollToItem(0) else gridState.animateScrollToItem(0)
                        }
                    },
                )
            }
            if (!hosted) {
                LibraryBottomControls(
                    actions = LibraryChrome.actions,
                    buttonSize = 56.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = contentPadding.calculateBottomPadding())
                        .onSizeChanged { ownControlsHeight = it.height },
                )
            }
        }
    }
    return true
}

/** How far the list scrolls the other way before the top search field leaves or comes back. */
private val TOP_SEARCH_TURN = 12.dp

/** The space the top search field takes before it is measured: the field and the gap above it. */
private val TOP_SEARCH_SPACE = 64.dp

/** Fades the list out under the status bar, so covers scrolling under it don't clash with its icons. */
@Composable
private fun StatusBarScrim(top: Dp) {
    val scrim = MaterialTheme.colorScheme.background
    Box(
        Modifier
            .fillMaxWidth()
            .height(top + 16.dp)
            .background(
                Brush.verticalGradient(
                    0f to scrim.copy(alpha = 0.92f),
                    top / (top + 16.dp) to scrim.copy(alpha = 0.85f),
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
