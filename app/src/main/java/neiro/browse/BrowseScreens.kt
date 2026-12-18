package neiro.browse

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import eu.kanade.presentation.browse.GlobalSearchScreen
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.tachiyomi.ui.browse.migration.sources.migrateSourceTab
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchViewModel
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SourceFilter
import kotlinx.serialization.Serializable
import mihon.core.navigation.BrowseSourceRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource

/** Mihon's Migrate tab as a page of its own, from Browse's menu. */
@Serializable
data object MigrateSourcesRoute : NavKey

/** Mihon's global search over every source, for "Search all N sources" (its own screen starts with pinned only). */
@Serializable
data class SearchAllRoute(val query: String) : NavKey

@Composable
fun MigrateSourcesScreen() {
    val navigator = LocalNavigator.current
    val tab = migrateSourceTab()
    val snackbarHostState = remember { SnackbarHostState() }
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(tab.titleRes),
                navigateUp = navigator::pop,
                actions = { AppBarActions(tab.actions) },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        tab.content(contentPadding, snackbarHostState)
    }
}

@Composable
fun SearchAllScreen(query: String) {
    val navigator = LocalNavigator.current
    // Created without a query so it doesn't search the pinned sources first
    val viewModel = assistedMetroViewModel<GlobalSearchViewModel, GlobalSearchViewModel.Factory> {
        create(initialQuery = "", initialExtensionFilter = null)
    }
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) {
        if (state.searchQuery.isNullOrEmpty()) {
            viewModel.updateSearchQuery(query)
            viewModel.setSourceFilter(SourceFilter.All)
        }
    }
    GlobalSearchScreen(
        state = state,
        navigateUp = navigator::pop,
        onChangeSearchQuery = viewModel::updateSearchQuery,
        onSearch = { viewModel.search() },
        getManga = { viewModel.getManga(it) },
        onChangeSearchFilter = viewModel::setSourceFilter,
        onToggleResults = viewModel::toggleFilterResults,
        onClickSource = { navigator.push(BrowseSourceRoute(it.id, state.searchQuery)) },
        onClickItem = { navigator.push(MangaRoute(it.id, true)) },
        onLongClickItem = { navigator.push(MangaRoute(it.id, true)) },
    )
}
