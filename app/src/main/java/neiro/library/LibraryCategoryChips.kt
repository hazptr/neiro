package neiro.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.category.visualName
import neiro.browse.BrowseChip
import neiro.home.HomePreferences
import neiro.library.FloatingLibraryBars.floatingChipRow
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import neiro.ui.keepHorizontalSwipes
import tachiyomi.domain.category.model.Category
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.util.collectAsState

/**
 * The library's categories as a row of chips like Browse's language chips, each with its title count when the
 * library shows counts. Draws them and returns true, or returns false, drawing nothing, for the classic library.
 */
@Composable
fun libraryCategoryChips(
    categories: List<Category>,
    pagerState: PagerState,
    getItemCountForCategory: (Category) -> Int?,
    onTabItemClick: (Int) -> Unit,
): Boolean {
    val classic by remember { HomePreferences.instance.classicLibrary }.collectAsState()
    if (classic) return false
    val currentPageIndex = pagerState.currentPage.coerceAtMost(categories.lastIndex)
    // The pager keeps its page number when the categories change (a search narrowing or clearing), so the category
    // being viewed is followed by id and its new page scrolled to
    val viewed = remember { ViewedCategory(categories) }
    LaunchedEffect(categories, currentPageIndex) {
        if (categories != viewed.categories) {
            viewed.categories = categories
            val page = categories.indexOfFirst { it.id == viewed.id }
            if (page >= 0) {
                if (page != pagerState.currentPage) pagerState.scrollToPage(page)
                return@LaunchedEffect
            }
        }
        viewed.id = categories.getOrNull(currentPageIndex)?.id
        // Also when the viewed category was left out and the page number stayed: the pager reports only page changes
        SearchCategories.onPage(currentPageIndex)
    }
    val listState = rememberLazyListState()
    // Centres the selected chip when it isn't fully in view, so swiping through the categories keeps it visible
    LaunchedEffect(currentPageIndex) {
        val layout = listState.layoutInfo
        val chip = layout.visibleItemsInfo.firstOrNull { it.index == currentPageIndex }
        val fullyVisible = chip != null &&
            chip.offset >= layout.viewportStartOffset &&
            chip.offset + chip.size <= layout.viewportEndOffset
        if (fullyVisible) return@LaunchedEffect
        val viewport = layout.viewportEndOffset - layout.viewportStartOffset
        val chipSize = chip?.size ?: layout.visibleItemsInfo.map { it.size }.average().toInt()
        listState.animateScrollToItem(currentPageIndex, scrollOffset = -(viewport - chipSize) / 2)
    }
    FloatingLibraryBars.ChipRowShown()
    LazyRow(
        modifier = Modifier
            .floatingChipRow()
            .tourTarget(TourTarget.CategoryChips)
            .keepHorizontalSwipes(),
        state = listState,
        contentPadding = PaddingValues(horizontal = MaterialTheme.padding.medium, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        itemsIndexed(categories, key = { _, category -> category.id }) { index, category ->
            val selected = index == currentPageIndex
            BrowseChip(
                text = category.visualName,
                floating = true,
                onClick = { onTabItemClick(index) },
                modifier = Modifier.semantics {
                    role = Role.Tab
                    this.selected = selected
                },
                selected = selected,
                count = getItemCountForCategory(category),
            )
        }
    }
    return true
}

/** The category last viewed, by id, and the list it was viewed in. */
private class ViewedCategory(var categories: List<Category>, var id: Long? = null)
