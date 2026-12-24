package neiro.filters

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel.Listing
import kotlinx.coroutines.flow.first
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FilterList
import neiro.filters.BrowseFilters.DefaultRetry
import neiro.filters.BrowseFilters.Event
import neiro.look.LookIcon
import neiro.look.LookWords
import neiro.look.appLook
import neiro.look.lookIcon
import neiro.look.lookWord
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The browse screen's chips: Popular, Latest and the saved filters in the user's order, scrolling and faded at the
 * edges they scroll past, then the Filter button.
 */
@Composable
fun BrowseSourceChips(filters: BrowseFilters) {
    val state by filters.state.collectAsState()
    BrowseSourceChips(
        listing = state.listing,
        listings = state.chipListings,
        active = state.activeSavedSearch,
        partlyRestoredIds = state.partlyRestoredIds,
        showFilter = filters.filterSheet.tree?.nodes?.isNotEmpty() == true,
        onListingClick = filters::setListing,
        onSavedSearchClick = filters::applySavedFilters,
        onSavedSearchLongClick = filters::openEditFilter,
        onFilterClick = filters::openFilters,
    )
}

/**
 * The filter sheet of the browse screen, with saving.
 */
@Composable
fun BrowseFilterSheet(filters: BrowseFilters) {
    val state by filters.state.collectAsState()
    SourceFilterSheet(
        state = filters.filterSheet,
        filterAlwaysChanges = state.filterAlwaysChanges,
        onDismissRequest = filters::closeDialog,
        onReset = filters::resetFilters,
        onFilter = filters::applySheetFilters,
        savedFilters = SavedFiltersUi(
            savedSearches = state.savedSearches,
            sheetQuery = state.sheetQuery,
            onSaveToSelected = filters::saveToSelected,
            onSaveAsNew = filters::saveAsNew,
            onDuplicate = filters::duplicateSelected,
        ),
        snackbarHostState = rememberSheetSnackbarHost(filters.sheetSnackbarHost),
    )
}

/**
 * The filter sheet without saving, for screens that only search, like migration's.
 */
@Composable
fun PlainFilterSheet(filters: BrowseFilters) {
    val state by filters.state.collectAsState()
    SourceFilterSheet(
        state = filters.filterSheet,
        filterAlwaysChanges = state.filterAlwaysChanges,
        onDismissRequest = filters::closeDialog,
        onReset = filters::resetFilters,
        onFilter = filters::applySheetFilters,
    )
}

/**
 * Tells the user when the source's filters couldn't be loaded, for screens without saved filters.
 */
@Composable
fun FilterLoadErrors(filters: BrowseFilters, snackbarHostState: SnackbarHostState) {
    val context = LocalContext.current
    LaunchedEffect(filters) {
        filters.eventFlow.collect { event ->
            if (event == Event.FiltersNotLoaded) {
                snackbarHostState.showSnackbar(context.stringResource(MR.strings.neiro_filters_sheet_not_loaded))
            }
        }
    }
}

/**
 * The saved filters sheet while it is open, and the snackbars of saved filters: in the open sheet, and again on the
 * screen if the sheet closes before the snackbar is done.
 */
@Composable
fun SavedFiltersHost(filters: BrowseFilters, snackbarHostState: SnackbarHostState) {
    val context = LocalContext.current
    LaunchedEffect(filters) {
        suspend fun showSnackbar(
            message: String,
            actionLabel: String? = null,
            duration: SnackbarDuration = SnackbarDuration.Short,
        ): SnackbarResult {
            val sheetHost = filters.sheetSnackbarHost.value
                ?: return snackbarHostState.showSnackbar(message, actionLabel, duration = duration)
            val result = sheetHost.showSnackbar(message, actionLabel, duration = duration)
            return if (result == SnackbarResult.Dismissed && filters.sheetSnackbarHost.value !== sheetHost) {
                snackbarHostState.showSnackbar(message, actionLabel, duration = duration)
            } else {
                result
            }
        }

        filters.eventFlow.collect { event ->
            when (event) {
                is Event.DefaultNotApplied -> {
                    val result = showSnackbar(
                        message = context.stringResource(
                            MR.strings.neiro_filters_default_not_applied,
                            event.savedSearch.name,
                        ),
                        actionLabel = context.stringResource(MR.strings.action_retry),
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        when (val retry = event.retry) {
                            DefaultRetry.Open -> filters.applyDefaultFilters(event.savedSearch)
                            is DefaultRetry.Search -> filters.searchWithDefault(retry.query)
                            is DefaultRetry.Genre -> filters.searchGenre(retry.name)
                        }
                    }
                }
                is Event.FiltersNotFound -> showSnackbar(
                    context.pluralStringResource(
                        MR.plurals.neiro_filters_not_found,
                        event.count,
                        event.count,
                        event.savedSearch.name,
                    ),
                )
                is Event.Saved -> showSnackbar(context.stringResource(MR.strings.neiro_filters_saved, event.name))
                is Event.Duplicated -> showSnackbar(
                    context.stringResource(MR.strings.neiro_filters_duplicated, event.name),
                )
                is Event.Deleted -> {
                    val name = event.savedSearch.name
                    val result = showSnackbar(
                        message = context.stringResource(MR.strings.neiro_filters_deleted, name),
                        actionLabel = context.stringResource(MR.strings.neiro_action_undo),
                        duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        filters.undoDelete(event) { attempt ->
                            if (attempt == 1) {
                                context.stringResource(MR.strings.neiro_filters_restored_name, name)
                            } else {
                                context.stringResource(MR.strings.neiro_filters_restored_name_numbered, name, attempt)
                            }
                        }
                    }
                }
                Event.FiltersNotLoaded -> showSnackbar(
                    context.stringResource(MR.strings.neiro_filters_sheet_not_loaded),
                )
                Event.SaveFailed -> showSnackbar(context.stringResource(MR.strings.neiro_filters_save_failed))
                Event.UpdateFailed -> showSnackbar(context.stringResource(MR.strings.neiro_filters_update_failed))
            }
        }
    }

    val state by filters.state.collectAsState()
    if (state.managing) {
        SavedFiltersSheet(
            listings = state.listings,
            savedSearches = state.savedSearches,
            partlyRestoredIds = state.partlyRestoredIds,
            onDismissRequest = filters::closeDialog,
            onReorder = filters::reorderListings,
            onEdit = filters::openEditFilter,
            onSetHidden = filters::setSavedFiltersHidden,
            onSetDefault = filters::setDefaultFilters,
            onRename = filters::renameSavedFilters,
            onDelete = filters::deleteSavedFilters,
            snackbarHostState = rememberSheetSnackbarHost(filters.sheetSnackbarHost),
        )
    }
}

/**
 * A snackbar host for a sheet, set as [current] while the sheet is open. Closing the sheet dismisses its snackbar.
 */
@Composable
private fun rememberSheetSnackbarHost(current: MutableState<SnackbarHostState?>): SnackbarHostState {
    val host = remember { SnackbarHostState() }
    DisposableEffect(host) {
        current.value = host
        onDispose {
            if (current.value === host) current.value = null
            host.currentSnackbarData?.dismiss()
        }
    }
    return host
}

@Composable
private fun BrowseSourceChips(
    listing: Listing,
    listings: List<BrowseListing>,
    active: SavedSearch?,
    partlyRestoredIds: Set<Long>,
    showFilter: Boolean,
    onListingClick: (Listing) -> Unit,
    onSavedSearchClick: (SavedSearch) -> Unit,
    onSavedSearchLongClick: (SavedSearch) -> Unit,
    onFilterClick: () -> Unit,
) {
    val adjusting = listing is Listing.Search && active == null
    val onItemClick = { item: BrowseListing ->
        when (item) {
            BrowseListing.Popular -> onListingClick(Listing.Popular)
            BrowseListing.Latest -> onListingClick(Listing.Latest)
            is BrowseListing.Saved -> onSavedSearchClick(item.savedSearch)
        }
    }
    val filterLabel = stringResource(
        if (adjusting) MR.strings.neiro_filters_adjust_filters else MR.strings.neiro_filters_new_filter,
    )
    val words = LookWords(
        words = listings.map { item ->
            val savedSearch = (item as? BrowseListing.Saved)?.savedSearch
            val state = stringResource(MR.strings.label_default).takeIf { savedSearch?.isDefault == true }
            lookWord(
                text = item.label,
                selected = item.isSelected(listing, active),
                onLongClick = savedSearch?.let { { onSavedSearchLongClick(it) } },
                onLongClickLabel = stringResource(MR.strings.neiro_filters_edit_filter),
                modifier = Modifier.semantics { if (state != null) stateDescription = state },
                maxWidth = if (savedSearch != null) 160.dp else Dp.Unspecified,
                note = stringResource(MR.strings.neiro_filters_partly_applied).takeIf {
                    savedSearch != null && savedSearch.id in partlyRestoredIds
                },
                onClick = { onItemClick(item) },
            )
        },
        selected = listings.indexOfFirst { it.isSelected(listing, active) }.takeIf { it >= 0 },
        end = lookWord(
            selected = adjusting,
            icon = lookIcon(LookIcon.FILTER, MaterialSymbols.Rounded.FilterList),
            contentDescription = stringResource(MR.strings.action_filter),
            onClickLabel = filterLabel,
            onClick = onFilterClick,
        ).takeIf { showFilter },
    )
    if (appLook.words(words, Modifier)) return
    val listState = rememberLazyListState()
    val background = MaterialTheme.colorScheme.surface
    val density = LocalDensity.current
    val edgePadding = MaterialTheme.padding.small
    val selectedIndex = listings.indexOfFirst { it.isSelected(listing, active) }.takeIf { it >= 0 }
    LaunchedEffect(selectedIndex, listings) {
        val index = selectedIndex ?: return@LaunchedEffect
        // Waits for the chips to be laid out, then scrolls only as far as brings the selected one clear of the fades
        val layout = snapshotFlow { listState.layoutInfo }.first { it.totalItemsCount == listings.size }
        val fade = with(density) { FADE_WIDTH.toPx() }
        val item = layout.visibleItemsInfo.find { it.index == index }
        if (item == null) {
            listState.animateScrollToItem(index)
            return@LaunchedEffect
        }
        val start = item.offset - layout.viewportStartOffset - fade
        val end = item.offset + item.size - (layout.viewportEndOffset - fade)
        when {
            start < 0 && listState.canScrollBackward -> listState.animateScrollBy(start)
            end > 0 && listState.canScrollForward -> listState.animateScrollBy(end)
        }
    }
    Row(
        modifier = Modifier.padding(end = edgePadding, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .drawWithContent {
                    drawContent()
                    val width = FADE_WIDTH.toPx()
                    if (listState.canScrollBackward) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(background, Color.Transparent),
                                startX = 0f,
                                endX = width,
                            ),
                            size = Size(width, size.height),
                        )
                    }
                    if (listState.canScrollForward) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, background),
                                startX = size.width - width,
                                endX = size.width,
                            ),
                            topLeft = Offset(size.width - width, 0f),
                        )
                    }
                },
            contentPadding = PaddingValues(horizontal = edgePadding),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            items(
                items = listings,
                key = {
                    when (it) {
                        is BrowseListing.Saved -> it.savedSearch.id
                        else -> it.toString()
                    }
                },
            ) { item ->
                val savedSearch = (item as? BrowseListing.Saved)?.savedSearch
                BrowseSourceChip(
                    selected = item.isSelected(listing, active),
                    onClick = { onItemClick(item) },
                    icon = item.icon,
                    label = item.label,
                    maxLabelWidth = if (savedSearch != null) 160.dp else Dp.Unspecified,
                    onLongClick = savedSearch?.let { { onSavedSearchLongClick(it) } },
                    onLongClickLabel = stringResource(MR.strings.neiro_filters_edit_filter),
                    stateDescription = stringResource(MR.strings.label_default).takeIf {
                        savedSearch?.isDefault == true
                    },
                    warning = stringResource(MR.strings.neiro_filters_partly_applied).takeIf {
                        savedSearch != null && savedSearch.id in partlyRestoredIds
                    },
                )
            }
        }
        if (showFilter) {
            BrowseSourceIconChip(
                selected = adjusting,
                onClick = onFilterClick,
                icon = MaterialSymbols.Rounded.FilterList,
                contentDescription = stringResource(MR.strings.action_filter),
                onClickLabel = filterLabel,
            )
        }
    }
}

private fun BrowseListing.isSelected(listing: Listing, active: SavedSearch?): Boolean = when (this) {
    BrowseListing.Popular -> listing == Listing.Popular
    BrowseListing.Latest -> listing == Listing.Latest
    is BrowseListing.Saved -> savedSearch.id == active?.id
}

private val FADE_WIDTH = 24.dp
