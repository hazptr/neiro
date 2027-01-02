package neiro.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.result.ResultEffect
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.ui.browse.BrowseShowExtensionsEvent
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel.Listing
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.main.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import mihon.core.metro.metroGraph
import mihon.core.navigation.BrowseSourceRoute
import mihon.core.navigation.ExtensionStoresRoute
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Extension
import mihon.icons.materialsymbols.rounded.SwapCalls
import neiro.home.WhileCurrentTab
import neiro.look.LocalBarScroll
import neiro.look.LocalTabSeen
import neiro.look.ShowOn
import neiro.look.clockHeight
import neiro.look.goesUp
import neiro.look.lookColors
import neiro.ui.SnackbarHost
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.roundToInt

/**
 * Draws Neiro's Browse in place of Mihon's tabbed one and returns true, so the rest of BrowseTab's content, after
 * the call, stays unused.
 */
@Composable
fun browseHome(): Boolean {
    BrowseHome()
    return true
}

/** What the list's rows do. */
internal class BrowseActions(
    val openSource: (Source) -> Unit,
    val openSheet: (SheetTarget) -> Unit,
    val install: (Extension.Available) -> Unit,
    val update: (Extension.Installed) -> Unit,
    val updateAll: () -> Unit,
    val cancel: (Extension) -> Unit,
)

@Composable
private fun BrowseHome() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val viewModel = metroViewModel<BrowseHomeViewModel>()
    val titleSearch = metroViewModel<TitleSearchViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val searchFocus = remember { FocusRequester() }

    var query by rememberSaveable { mutableStateOf("") }
    // A language or the updates
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val hasUpdates = state.updates.isNotEmpty()
    // The chip at once, the list when it is worked out
    val selected = chosen?.takeIf { if (it == UPDATES) hasUpdates else it in state.languageWords }
    LaunchedEffect(chosen) { viewModel.choose(chosen) }
    var sheetTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val sheet = SheetTarget.restore(sheetTarget)
    var showDisabled by rememberSaveable { mutableStateOf(false) }
    var addLanguage by rememberSaveable { mutableStateOf(false) }
    var getSources by rememberSaveable { mutableStateOf(false) }
    var updatedDetails by rememberSaveable { mutableStateOf<List<String>?>(null) }

    val actions = remember(viewModel, navigator) {
        BrowseActions(
            openSource = { source ->
                if (viewModel.needsFolder(source)) {
                    viewModel.askForFolder()
                } else {
                    navigator.push(BrowseSourceRoute(source.id, Listing.Popular.query))
                }
            },
            openSheet = { sheetTarget = SheetTarget.save(it) },
            install = viewModel::install,
            update = viewModel::update,
            updateAll = viewModel::updateAll,
            cancel = viewModel::cancel,
        )
    }

    LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }
    val bars = LocalBarScroll.current
    // Getting sources is no reading, and a search narrows as one types
    bars?.Stay(getSources || query.isNotBlank())
    bars?.ShowOn(selected)

    // A tap on the Browse tab while it shows, or holding it, puts the cursor in the search box, in place of Mihon's
    // global search
    ResultEffect<Unit>(resultKey = TopLevelRoute.Browse.reselectEventKey) {
        getSources = false
        // The field comes with this frame when the tab was opened for it
        withFrameNanos {}
        searchFocus.requestFocus()
        bars?.show()
    }

    // From the notification about updates
    ResultEffect<BrowseShowExtensionsEvent> {
        getSources = false
        query = ""
        chosen = UPDATES
    }
    ResultEffect<GetSourcesEvent> {
        getSources = true
        query = ""
    }
    // Back to all once they are through. The app may have been started for them, then the stores tell first
    var updatesSeen by remember(chosen) { mutableStateOf(false) }
    LaunchedEffect(chosen, hasUpdates) {
        if (chosen != UPDATES) return@LaunchedEffect
        if (hasUpdates) {
            updatesSeen = true
        } else {
            if (!updatesSeen) delay(UPDATES_WAIT_MS)
            chosen = null
        }
    }

    // Title results follow the typing once it pauses, and the sources searched when they change; a query starting a
    // source's or store extension's name is someone looking for that source, so titles wait for a tap, as they always
    // do with live title search off
    val liveSearch by remember { context.metroGraph<BrowseGraph>().browsePreferences.liveTitleSearch }.collectAsState()
    val searchedSources = listOf(state.pinned.map { it.id }, state.hiddenSources, state.enabledLanguages)
    val namesSource = worked(query, state) { state.isNamedBy(query) } == true
    val askTitleSearch = namesSource || !liveSearch
    // Not for a tab left before the pause was over
    val isSeen = LocalTabSeen.current
    LaunchedEffect(query, searchedSources, askTitleSearch, isSeen) {
        if (!isSeen) return@LaunchedEffect
        titleSearch.onQueryChange(query)
        if (query.isBlank() || askTitleSearch) return@LaunchedEffect
        delay(SEARCH_DEBOUNCE_MS)
        titleSearch.searchTitles(query, searchedSources)
    }

    // Collected rather than keyed on, since clearing the names would cancel the snackbar showing them
    // Only on the Browse page actually open, not one the home pager shows during a swipe
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    WhileCurrentTab(TopLevelRoute.Browse) {
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.updated.filter { it.isNotEmpty() }.collect { names ->
                    viewModel.updatedSeen()
                    val result = snackbarHostState.showSnackbar(
                        message = context.pluralStringResource(MR.plurals.neiro_browse_updated, names.size, names.size),
                        actionLabel = context.stringResource(MR.strings.neiro_browse_details),
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) updatedDetails = names
                }
            }
        }
    }

    BackHandler(enabled = getSources || query.isNotEmpty()) {
        if (getSources) getSources = false else query = ""
    }

    if (getSources) {
        GetSourcesPage(
            state = state,
            viewModel = viewModel,
            actions = actions,
            onAddLanguage = { addLanguage = true },
            onBack = { getSources = false },
        )
    } else {
        val menu = listOf(
            AppBar.OverflowAction(
                title = stringResource(MR.strings.label_migration),
                icon = MaterialSymbols.Rounded.SwapCalls,
                onClick = { navigator.push(MigrateSourcesRoute) },
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.extensionStores),
                icon = MaterialSymbols.Rounded.Extension,
                onClick = { navigator.push(ExtensionStoresRoute) },
            ),
        )

        // No title bar: the bottom bar already names the screen, so the search bar leads, holding the menu
        Scaffold(
            topBar = {
                neiro.ui.SearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = stringResource(MR.strings.neiro_browse_search_hint),
                    menu = menu,
                    focusRequester = searchFocus,
                    modifier = Modifier
                        .goesUp(bars, clockHeight())
                        .background(lookColors.bg)
                        // Taps beside it don't go to the rows under it
                        .pointerInput(Unit) {}
                        .windowInsetsPadding(
                            ScaffoldDefaults.contentWindowInsets
                                .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                        ),
                    onSearch = { if (query.isNotBlank()) titleSearch.searchTitles(query, searchedSources) },
                )
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { contentPadding ->
            val layoutDirection = LocalLayoutDirection.current
            val top = contentPadding.calculateTopPadding()
            Box(
                modifier = Modifier.fillMaxSize().padding(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                ),
            ) {
                val listPadding = PaddingValues(top = top, bottom = contentPadding.calculateBottomPadding() + 8.dp)
                neiro.preview.SeriesPullRefresh(
                    refreshing = state.isRefreshing,
                    enabled = !state.isLoading && query.isBlank(),
                    onRefresh = viewModel::refresh,
                    indicatorPadding = PaddingValues(top = top),
                ) {
                    when {
                        state.isLoading -> LoadingScreen(Modifier.padding(top = top))

                        query.isNotBlank() -> BrowseSearchContent(
                            query = query,
                            state = state,
                            titleSearch = titleSearch,
                            askTitleSearch = askTitleSearch,
                            onSearchTitles = { titleSearch.searchTitles(query, searchedSources) },
                            onOpenDisabled = { showDisabled = true },
                            // Without an extension they are what is under the search
                            onGetSources = { if (state.installed.isEmpty()) query = "" else getSources = true },
                            actions = actions,
                            onToggleStore = viewModel::toggleStore,
                            contentPadding = listPadding,
                        )

                        state.installed.isEmpty() -> GetSourcesContent(
                            state = state,
                            firstRun = true,
                            actions = actions,
                            onToggleLanguage = viewModel::toggleLanguage,
                            onAllLanguagesOff = { viewModel.setAllLanguages(false) },
                            onAddLanguage = { addLanguage = true },
                            onToggleStore = viewModel::toggleStore,
                            onToggleAdult = viewModel::toggleAdultOffers,
                            contentPadding = listPadding,
                        )

                        else -> BrowseHomeContent(
                            state = state,
                            selected = selected,
                            actions = actions,
                            onSelect = { chosen = it },
                            onHideLanguage = viewModel::toggleLanguage,
                            onAddLanguage = { addLanguage = true },
                            onOpenDisabled = { showDisabled = true },
                            onGetSources = { getSources = true },
                            contentPadding = listPadding,
                        )
                    }
                }
                // Under the field, wherever that is
                neiro.ui.RefreshLine(
                    refreshing = state.isRefreshing,
                    modifier = Modifier.offset {
                        IntOffset(0, top.roundToPx() - (bars?.headerGone()?.roundToInt() ?: 0))
                    },
                )
            }
        }
    }

    if (showDisabled) {
        DisabledSheet(
            state = state,
            onOpen = {
                showDisabled = false
                sheetTarget = SheetTarget.save(SheetTarget.Package(it.pkgName))
            },
            onRemove = { it.forEach(viewModel::uninstall) },
            onDismissRequest = { showDisabled = false },
        )
    }

    sheet?.let { target ->
        SourceSheet(
            target = target,
            state = state,
            viewModel = viewModel,
            actions = actions,
            onDismissRequest = { sheetTarget = null },
        )
    }

    if (addLanguage) {
        AddLanguageSheet(
            state = state,
            // On Get sources its suggested languages are already a tap away
            shown = if (getSources) state.enabledLanguages + getSourcesSuggestions(state) else state.enabledLanguages,
            onAdd = {
                viewModel.toggleLanguage(it)
                addLanguage = false
            },
            onAll = {
                viewModel.setAllLanguages(it)
                addLanguage = false
            },
            onDismissRequest = { addLanguage = false },
        )
    }

    updatedDetails?.let { names ->
        UpdatedDialog(names = names, onDismissRequest = { updatedDetails = null })
    }
}

private const val SEARCH_DEBOUNCE_MS = 500L
private const val UPDATES_WAIT_MS = 30_000L
