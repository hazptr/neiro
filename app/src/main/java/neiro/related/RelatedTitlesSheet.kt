package neiro.related

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import eu.kanade.presentation.browse.components.InLibraryBadge
import eu.kanade.presentation.browse.components.RemoveMangaDialog
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.library.components.CommonMangaItemDefaults
import eu.kanade.presentation.library.components.MangaComfortableGridItem
import eu.kanade.presentation.library.components.MangaCompactGridItem
import eu.kanade.presentation.manga.DuplicateMangaDialog
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import mihon.core.navigation.CategoryRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.feature.migration.dialog.MigrateMangaDialog
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Refresh
import neiro.filters.BrowseSourceChip
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.related.RelatedTitlesSheetViewModel.Chip
import neiro.related.RelatedTitlesSheetViewModel.Dialog
import neiro.related.RelatedTitlesSheetViewModel.Result
import neiro.ui.TitledSheet
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen

/** The series screen's "More like this" sheet, shared by everything in the screen that opens it. */
@Composable
internal fun rememberRelatedTitlesSheet(mangaId: Long): RelatedTitlesSheetViewModel =
    assistedMetroViewModel<RelatedTitlesSheetViewModel, RelatedTitlesSheetViewModel.Factory> {
        create(mangaId = mangaId)
    }

/**
 * Hosts the "More like this" sheet for the series screen, where it stays composed (the phone's header overlay, the
 * tablet's info pane), so the row and the overflow entry only open it. Also for sources without related titles now,
 * whose stored list the row may still show.
 */
@Composable
fun RelatedTitlesSheetHost(manga: Manga, source: Source) {
    val viewModel = rememberRelatedTitlesSheet(manga.id)
    // The screen's own ViewModel, to refresh the series for a source that gives its list only with an update
    val owner = LocalViewModelStoreOwner.current
    val mangaViewModel = remember(owner) {
        owner?.let { runCatching { ViewModelProvider.create(it, ExistingOnly)[MangaViewModel::class] }.getOrNull() }
    }
    LaunchedEffect(manga, source, mangaViewModel) {
        viewModel.bind(manga, source, mangaViewModel?.let { screen -> { screen.fetchAllFromSource() } })
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    if (state.open) {
        // Read only while the sheet is open, and only the one flag: the screen's state changes all the time
        val screen = mangaViewModel?.state?.collectAsStateWithLifecycle()
        val seriesRefreshing by remember(screen) {
            derivedStateOf { (screen?.value as? MangaViewModel.State.Success)?.isRefreshingData == true }
        }
        RelatedTitlesSheet(
            viewModel = viewModel,
            state = state,
            refreshing = state.refreshingChips.isNotEmpty() || seriesRefreshing,
            onTitleClick = { title ->
                scope.launch {
                    // By source and url: a cleared database may have given the shown id to another title
                    val id = viewModel.entryId(title) ?: return@launch
                    viewModel.close()
                    navigator.push(MangaRoute(id, true))
                }
            },
            onTitleLongClick = { title ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                scope.launch(Dispatchers.IO) { viewModel.onLongClick(title) }
            },
        )
    }

    val onDismissRequest = { viewModel.setDialog(null) }
    when (val dialog = state.dialog) {
        is Dialog.AddDuplicateManga -> DuplicateMangaDialog(
            duplicates = dialog.duplicates,
            onDismissRequest = onDismissRequest,
            onConfirm = { viewModel.addFavorite(dialog.manga) },
            onOpenManga = {
                viewModel.close()
                navigator.push(MangaRoute(it.id))
            },
            onMigrate = { viewModel.setDialog(Dialog.Migrate(dialog.manga, it)) },
        )
        is Dialog.Migrate -> MigrateMangaDialog(
            current = dialog.current,
            target = dialog.target,
            onClickTitle = {
                viewModel.close()
                navigator.push(MangaRoute(dialog.current.id))
            },
            onDismissRequest = onDismissRequest,
        )
        is Dialog.RemoveManga -> RemoveMangaDialog(
            onDismissRequest = onDismissRequest,
            onConfirm = { viewModel.changeMangaFavorite(dialog.manga) },
            mangaToRemove = dialog.manga,
        )
        is Dialog.ChangeMangaCategory -> ChangeCategoryDialog(
            initialSelection = dialog.initialSelection,
            onDismissRequest = onDismissRequest,
            onEditCategories = {
                viewModel.close()
                navigator.push(CategoryRoute)
            },
            onConfirm = { include, _ ->
                viewModel.changeMangaFavorite(dialog.manga)
                viewModel.moveMangaToCategories(dialog.manga, include)
            },
        )
        null -> {}
    }
}

/** [titles] without the series locked views hide; null until the locks are read. */
@Composable
private fun shownTitles(titles: List<Manga>): List<Manga>? {
    val keys by remember { HiddenSeries.hiddenKeys }.collectAsStateWithLifecycle(null)
    return remember(titles, keys) { keys?.let { HiddenSeries.listed(titles, it, ::SeriesKey) } }
}

/** Starts at half height and drags to full; the grid scrolls inside it. */
@Composable
private fun RelatedTitlesSheet(
    viewModel: RelatedTitlesSheetViewModel,
    state: RelatedTitlesSheetViewModel.State,
    refreshing: Boolean,
    onTitleClick: (Manga) -> Unit,
    onTitleLongClick: (Manga) -> Unit,
) {
    TitledSheet(
        title = stringResource(MR.strings.related_titles_more_like_this),
        onDismissRequest = viewModel::close,
        modifier = Modifier.fillMaxSize(),
        action = if (state.canRefresh(state.selected)) {
            { RefreshButton(refreshing, viewModel::refresh) }
        } else {
            null
        },
    ) {
        ChipRow(state, onSelect = viewModel::select)
        Box(Modifier.weight(1f)) {
            when (val result = state.selected?.let { state.results[it] } ?: Result.Loading) {
                Result.Loading -> LoadingScreen(Modifier.height(STATE_HEIGHT))
                is Result.Error -> EmptyScreen(
                    message = with(LocalContext.current) { result.throwable.formattedMessage },
                    modifier = Modifier.height(STATE_HEIGHT),
                    actions = listOf(
                        EmptyScreenAction(
                            MR.strings.action_retry,
                            MaterialSymbols.Rounded.Refresh,
                            viewModel::retry,
                        ),
                    ),
                )
                is Result.Success -> Column {
                    result.error?.let { error ->
                        Text(
                            text = with(LocalContext.current) { error.formattedMessage },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    val titles = shownTitles(result.titles)
                    when {
                        titles == null -> LoadingScreen(Modifier.height(STATE_HEIGHT))
                        titles.isEmpty() -> EmptyScreen(MR.strings.no_results_found, Modifier.height(STATE_HEIGHT))
                        else -> TitleGrid(viewModel, titles, onTitleClick, onTitleLongClick)
                    }
                }
            }
        }
    }
}

/** Fetches the shown chips again; a spinner in its place while that, or the series' refresh, runs. */
@Composable
private fun RefreshButton(refreshing: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (refreshing) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            IconButton(onClick = onClick) {
                Icon(
                    MaterialSymbols.Rounded.Refresh,
                    contentDescription = stringResource(MR.strings.action_webview_refresh),
                )
            }
        }
    }
}

@Composable
private fun ChipRow(state: RelatedTitlesSheetViewModel.State, onSelect: (Chip) -> Unit) {
    val suggested = stringResource(MR.strings.related_titles_suggested)
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(state.chips, key = { it.toString() }) { chip ->
            val selected = chip == state.selected
            BrowseSourceChip(
                selected = selected,
                onClick = { onSelect(chip) },
                icon = MaterialSymbols.Rounded.Check.takeIf { selected },
                label = when (chip) {
                    Chip.Source -> state.sourceName.takeIf { it.isNotBlank() && it.length <= MAX_SOURCE_LABEL }
                        ?: suggested
                    is Chip.Keyword -> chip.keyword
                },
                maxLabelWidth = MAX_CHIP_WIDTH,
            )
        }
    }
}

/** Browse's grid: its columns, its comfortable or compact items, with the same in-library badge and dimming. */
@Composable
private fun TitleGrid(
    viewModel: RelatedTitlesSheetViewModel,
    titles: List<Manga>,
    onTitleClick: (Manga) -> Unit,
    onTitleLongClick: (Manga) -> Unit,
) {
    val orientation = LocalConfiguration.current.orientation
    val columns = remember(orientation) { viewModel.getColumns(orientation) }
    val comfortable = remember { viewModel.comfortable }
    LazyVerticalGrid(
        columns = columns,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridVerticalSpacer),
        horizontalArrangement = Arrangement.spacedBy(CommonMangaItemDefaults.GridHorizontalSpacer),
    ) {
        items(titles, key = { it.url }) { title ->
            val manga by viewModel.observe(title)
            val coverData = MangaCover(
                mangaId = manga.id,
                sourceId = manga.source,
                isMangaFavorite = manga.favorite,
                url = manga.thumbnailUrl,
                lastModified = manga.coverLastModified,
            )
            val coverAlpha = if (manga.favorite) CommonMangaItemDefaults.BrowseFavoriteCoverAlpha else 1f
            if (comfortable) {
                MangaComfortableGridItem(
                    title = manga.title,
                    coverData = coverData,
                    coverAlpha = coverAlpha,
                    coverBadgeStart = { InLibraryBadge(enabled = manga.favorite) },
                    onLongClick = { onTitleLongClick(manga) },
                    onClick = { onTitleClick(manga) },
                )
            } else {
                MangaCompactGridItem(
                    title = manga.title,
                    coverData = coverData,
                    coverAlpha = coverAlpha,
                    coverBadgeStart = { InLibraryBadge(enabled = manga.favorite) },
                    onLongClick = { onTitleLongClick(manga) },
                    onClick = { onTitleClick(manga) },
                )
            }
        }
    }
}

// Tall enough to sit inside the half-height sheet
private val STATE_HEIGHT = 280.dp
private val MAX_CHIP_WIDTH = 200.dp
private const val MAX_SOURCE_LABEL = 16
