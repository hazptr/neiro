package neiro.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.Search
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active

/**
 * The tablet rail in Neiro's layout, where the library has no tab of its own: Search, a tile per top-level view
 * (scrolling when they don't fit), the other tabs ([tabs], each drawn by [tab]) and Continue reading. A tile opens the
 * library on its view ([onOpenLibrary]); the tile of the view shown, tapped again, opens the filter sheet. [libraryShown]
 * is whether the library is the tab shown; no tile is selected while it isn't.
 */
@Composable
fun <T> LibraryRail(
    tabs: List<T>,
    libraryShown: Boolean,
    onOpenLibrary: () -> Unit,
    tab: @Composable (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Only the library's published views and its actions: its state, collected here, would keep the library's
    // pipeline running while another tab is shown
    val viewModel = metroViewModel<LibraryViewModel>()
    val libraryViews = remember { LibraryViews.instance }
    val selectedId by libraryViews.selected.collectAsStateWithLifecycle()
    val current by libraryViews.currentViews
        .collectAsStateWithLifecycle(libraryViews.views.value to libraryViews.nesting.value)
    val (views, nesting) = current
    // The library's search, up while it is shown
    val actions = LibraryChrome.actions.takeIf { libraryShown }
    val context = LocalContext.current
    val activeFilters by remember { context.metroGraph<LibraryControlsGraph>().libraryFilters.active() }
        .collectAsStateWithLifecycle(emptyList())
    val withoutTile by remember { libraryViews.withoutTile }
        .collectAsStateWithLifecycle(remember { libraryViews.withoutTileNow })
    val tree = remember(views, nesting, withoutTile, selectedId) {
        LibraryViews.tiles(LibraryViews.tree(views, nesting), withoutTile, selectedId)
    }
    // A view the library no longer has shows the first, as the library does
    val shownIndex = tree.indexOfFirst { node ->
        node.view.id == selectedId || node.children.any { it.id == selectedId }
    }.coerceAtLeast(0)
    val shownId = if (views.any { it.id == selectedId }) selectedId else tree.firstOrNull()?.view?.id
    // The library list narrowed by a search or filter: no unread badges on the tiles
    val look = rememberViewLooks(narrowed = actions != null && (!actions.query.isNullOrEmpty() || actions.hasFilters))
    val menu = rememberViewMenu()
    val unlocker = rememberViewUnlocker()
    val searchOpen = actions?.query != null

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(RAIL_WIDTH)
            .background(MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp))
            .windowInsetsPadding(
                WindowInsets.systemBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SearchButton(
            open = searchOpen,
            hasFilters = activeFilters.isNotEmpty(),
            onClick = {
                if (searchOpen) {
                    viewModel.search(null)
                } else {
                    onOpenLibrary()
                    if (viewModel.state.value.searchQuery == null) {
                        SearchFocus.request()
                        viewModel.search("")
                    }
                }
            },
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        val listState = rememberLazyListState()
        CenterSelected(listState, shownIndex)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .tourTarget(TourTarget.LibraryViews),
            state = listState,
            contentPadding = PaddingValues(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(tree, key = { it.view.id }) { node ->
                val name = viewName(node.view)
                ViewTile(
                    name = name,
                    look = look(node.view),
                    selected = libraryShown && tree.getOrNull(shownIndex) === node,
                    onClick = {
                        if (libraryShown && shownId == node.view.id) {
                            viewModel.showSettingsDialog()
                        } else {
                            unlocker.open(node.view, name) {
                                libraryViews.select(node.view.id)
                                onOpenLibrary()
                            }
                        }
                    },
                    onLongClick = { unlocker.hold(node.view, name) { menu.open(node.view, ViewMenuPlace.Tile) } },
                ) { ViewMenu(menu, node.view, ViewMenuPlace.Tile) }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tabs.forEach { tab(it) }
        }
        RailContinue(Modifier.padding(top = 8.dp, bottom = 12.dp))
    }
}

/** The rail's round Search button; a dot while filters are on. */
@Composable
private fun SearchButton(open: Boolean, hasFilters: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier
            .size(RAIL_BUTTON)
            .tourTarget(TourTarget.LibrarySearch),
        shape = CircleShape,
        color = if (open) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (open) colors.onSecondaryContainer else colors.onSurface,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(MaterialSymbols.Rounded.Search, contentDescription = stringResource(MR.strings.action_search))
            if (hasFilters) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 14.dp, end = 14.dp)
                        .size(8.dp)
                        .background(colors.active, CircleShape),
                )
            }
        }
    }
}

/** The library series read last as the round Continue reading button, the Search button's size. */
@Composable
private fun RailContinue(modifier: Modifier) {
    val context = LocalContext.current
    val next by remember { context.metroGraph<LibraryControlsGraph>().libraryContinue.next }
        .collectAsStateWithLifecycle()
    val item = next ?: return
    ContinueButton(item, RAIL_BUTTON, modifier)
}

/**
 * The top of the library's grid with the rail: the shown view's subviews as pills (the rail holds the top-level views),
 * the filter sheet and ⋮ to their right, the filters that are on as one chip. With search open, the search field takes
 * the row and the pills move under it.
 */
@Composable
internal fun LibraryRailHeader(
    tree: List<ViewNode>,
    shown: Category,
    count: (Category) -> Int?,
    modifier: Modifier = Modifier,
) {
    val actions = LibraryChrome.actions
    val look = rememberViewLooks()
    val menu = rememberViewMenu()
    val unlocker = rememberViewUnlocker()
    val node = tree.firstOrNull { node ->
        node.view.id == shown.id || node.children.any { it.id == shown.id }
    }
    Column(modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        if (actions?.query != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp)
                    .height(56.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                SearchRow(actions, Modifier)
            }
            if (node != null) SubviewPills(node, shown, look, count, menu, unlocker)
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (node != null) SubviewPills(node, shown, look, count, menu, unlocker)
                }
                if (actions != null) {
                    // Its own row, so the ⋮ menu opens at the ⋮, not at the header's start
                    Row {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_filter),
                                    icon = MaterialSymbols.Rounded.FilterList,
                                    iconTint = MaterialTheme.colorScheme.active.takeIf { actions.hasFilters },
                                    onClick = actions.onFilter,
                                    modifier = Modifier.tourTarget(TourTarget.LibraryFilters),
                                ),
                            ) + libraryMenu(actions, shown.id),
                        )
                    }
                }
            }
        }
        ActiveFiltersChip()
    }
}

private val RAIL_WIDTH = 96.dp
private val RAIL_BUTTON = 56.dp
