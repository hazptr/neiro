package neiro.library

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.tachiyomi.ui.library.LibraryViewModel
import kotlinx.coroutines.flow.first
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.lookColors
import neiro.look.lookSelected
import neiro.story.Quiet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The tablet rail in Neiro's layout, where the library has no tab of its own: the top-level views as words
 * (scrolling when they don't fit) and the other tabs ([tabs], each drawn by [tab]). A word opens the library on its
 * view ([onOpenLibrary]); that of the view shown, tapped again, opens the filter sheet. [libraryShown] is whether the
 * library is the tab shown; no word is selected while it isn't.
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
    // The library's search and filters, while it is shown
    val actions = LibraryChrome.actions.takeIf { libraryShown }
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
    // The library list narrowed by a search or filter: no unread counts by the names
    val look = rememberViewLooks(narrowed = actions != null && (!actions.query.isNullOrEmpty() || actions.hasFilters))
    val menu = rememberViewMenu()
    val unlocker = rememberViewUnlocker()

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
        val listState = rememberLazyListState()
        CenterSelected(listState, shownIndex)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            items(tree, key = { it.view.id }) { node ->
                val name = viewName(node.view)
                RailWord(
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
                    menu = { ViewMenu(menu, node.view, ViewMenuPlace.Tile) },
                )
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tabs.forEach { tab(it) }
        }
    }
}

/**
 * Scrolls [state] to bring item [index] into view, centred, when it isn't fully in view (clear of the row's padding at
 * either end), once the row has been laid out.
 */
@Composable
private fun CenterSelected(state: LazyListState, index: Int) {
    LaunchedEffect(index) {
        val layout = snapshotFlow { state.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val end = layout.viewportEndOffset - layout.afterContentPadding
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (item != null && item.offset >= 0 && item.offset + item.size <= end) return@LaunchedEffect
        val viewport = layout.viewportEndOffset - layout.viewportStartOffset
        val size = item?.size ?: layout.visibleItemsInfo.map { it.size }.average().toInt()
        state.animateScrollToItem(index, scrollOffset = -(viewport - size) / 2)
        // Near the ends the row can't centre it; make sure it's whole
        val after = state.layoutInfo
        val placed = after.visibleItemsInfo.firstOrNull { it.index == index } ?: return@LaunchedEffect
        val overflow = placed.offset + placed.size - (after.viewportEndOffset - after.afterContentPadding)
        if (overflow > 0) state.animateScrollBy(overflow.toFloat())
    }
}

/** A view's name, with its unread chapters and marks. [menu] is the view's menu, anchored to it. */
@Composable
private fun RailWord(
    name: String,
    look: ViewLook,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    menu: @Composable () -> Unit,
) {
    val colors = lookColors
    val mark = if (selected) {
        lookSelected() ?: Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.medium)
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .fillMaxWidth()
            .then(mark)
            .semantics { this.selected = selected }
            .combinedClickable(role = Role.Tab, onClick = onClick, onLongClick = onLongClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = appLook.fitted(MaterialTheme.typography.titleSmall, name),
                color = if (selected) colors.ink else colors.mid,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (look.unread > 0) {
                Quiet(
                    text = "${grouped(look.unread.toInt())} ${stringResource(MR.strings.unread).lowercase()}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        ViewMarks(look)
        menu()
    }
}

private val RAIL_WIDTH = 144.dp
