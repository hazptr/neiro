package neiro.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.more.settings.screen.browse.ExtensionStoresScreen
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel.Listing
import eu.kanade.tachiyomi.ui.main.MainActivity
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Search
import neiro.extension.ExtensionAutoUpdates
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen

/**
 * Draws Neiro's Browse in place of Mihon's tabbed one. Always true, so the rest of BrowseTab's content, after the
 * call, stays unused.
 */
@Composable
fun browseHome(): Boolean {
    BrowseHome()
    return true
}

private val focusSearch = Channel<Unit>(1, BufferOverflow.DROP_OLDEST)

/** Puts the cursor in Browse's search box, for a tap on the Browse tab while it shows. Always true. */
fun focusBrowseSearch(): Boolean {
    focusSearch.trySend(Unit)
    return true
}

/** What the list's rows do. */
internal class BrowseActions(
    val openSource: (Source) -> Unit,
    val openSheet: (SheetTarget) -> Unit,
    val install: (Extension.Available) -> Unit,
    val update: (Extension.Installed) -> Unit,
    val cancel: (Extension) -> Unit,
)

@Composable
private fun BrowseHome() {
    val context = LocalContext.current
    val navigator = LocalNavigator.currentOrThrow
    val viewModel = metroViewModel<BrowseHomeViewModel>()
    val titleSearch = metroViewModel<TitleSearchViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val searchFocus = remember { FocusRequester() }

    var query by rememberSaveable { mutableStateOf("") }
    var chosenLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    // A chip that went away selects nothing
    val selected = chosenLanguage?.takeIf { it in state.languageOrder }
    var sheetTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val sheet = SheetTarget.restore(sheetTarget)
    var showDisabled by rememberSaveable { mutableStateOf(false) }
    var addLanguage by rememberSaveable { mutableStateOf(false) }
    var getSources by rememberSaveable { mutableStateOf(false) }
    var updatedDetails by remember { mutableStateOf<List<String>?>(null) }

    val actions = remember(viewModel, navigator) {
        BrowseActions(
            openSource = { source ->
                navigator.push(BrowseSourceScreen(source.id, Listing.Popular.query))
            },
            openSheet = { sheetTarget = SheetTarget.save(it) },
            install = viewModel::install,
            update = viewModel::update,
            cancel = viewModel::cancel,
        )
    }

    LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }

    LaunchedEffect(Unit) {
        focusSearch.receiveAsFlow().collect {
            getSources = false
            searchFocus.requestFocus()
        }
    }

    // Title results follow the typing once it pauses, and the sources searched when they change; a query starting a
    // source's or store extension's name is someone looking for that source, so titles wait for a tap
    val searchedSources = listOf(state.pinned.map { it.id }, state.hiddenSources, state.enabledLanguages)
    val namesSource = remember(query, state.entries, state.offers) {
        startsAName(
            query,
            state.entries.asSequence().flatMap(state::searchNames) + state.offers.asSequence().flatMap(::searchNames),
        )
    }
    LaunchedEffect(query, searchedSources) {
        titleSearch.onQueryChange(query)
        if (query.isBlank() || namesSource) return@LaunchedEffect
        delay(SEARCH_DEBOUNCE_MS)
        titleSearch.searchTitles(query, searchedSources)
    }

    // Collected rather than keyed on, since clearing the names would cancel the snackbar showing them
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ExtensionAutoUpdates.updated.filter { it.isNotEmpty() }.collect { names ->
                ExtensionAutoUpdates.clearUpdated()
                val result = snackbarHostState.showSnackbar(
                    message = context.pluralStringResource(MR.plurals.neiro_browse_updated, names.size, names.size),
                    actionLabel = context.stringResource(MR.strings.neiro_browse_details),
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) updatedDetails = names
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
                onClick = { navigator.push(MigrateSourcesScreen()) },
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.extensionStores),
                onClick = { navigator.push(ExtensionStoresScreen()) },
            ),
        )

        // No title bar: the bottom bar already names the screen, so the search bar leads, holding the menu
        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { contentPadding ->
            val layoutDirection = LocalLayoutDirection.current
            Column(
                modifier = Modifier.padding(
                    top = contentPadding.calculateTopPadding(),
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    end = contentPadding.calculateEndPadding(layoutDirection),
                ),
            ) {
                SearchField(query = query, onQueryChange = { query = it }, menu = menu, focusRequester = searchFocus)
                val listPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + 8.dp)
                Box(modifier = Modifier.fillMaxSize()) {
                    neiro.preview.SeriesPullRefresh(
                        refreshing = state.isRefreshing,
                        enabled = !state.isLoading && query.isBlank(),
                        onRefresh = viewModel::refresh,
                    ) {
                        when {
                            state.isLoading -> LoadingScreen()
                            query.isNotBlank() -> BrowseSearchContent(
                                query = query,
                                state = state,
                                titleSearch = titleSearch,
                                askTitleSearch = namesSource,
                                onSearchTitles = { titleSearch.searchTitles(query, searchedSources) },
                                actions = actions,
                                contentPadding = listPadding,
                            )
                            state.installed.isEmpty() -> GetSourcesContent(
                                state = state,
                                firstRun = true,
                                actions = actions,
                                onToggleLanguage = viewModel::toggleLanguage,
                                onAddLanguage = { addLanguage = true },
                                onToggleStore = viewModel::toggleStore,
                                onToggleAdult = viewModel::toggleAdultOffers,
                                contentPadding = listPadding,
                            )
                            else -> BrowseHomeContent(
                                state = state,
                                selected = selected,
                                actions = actions,
                                onSelect = { chosenLanguage = it },
                                onHideLanguage = viewModel::toggleLanguage,
                                onAddLanguage = { addLanguage = true },
                                onOpenDisabled = { showDisabled = true },
                                onGetSources = { getSources = true },
                                contentPadding = listPadding,
                            )
                        }
                    }
                    neiro.ui.RefreshLine(refreshing = state.isRefreshing)
                }
            }
        }
    }

    if (showDisabled) {
        DisabledSheet(
            state = state,
            onOpen = {
                showDisabled = false
                sheetTarget = SheetTarget.save(SheetTarget.Disabled(it.pkgName))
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
            onDismissRequest = { addLanguage = false },
        )
    }

    updatedDetails?.let { names ->
        UpdatedDialog(names = names, onDismissRequest = { updatedDetails = null })
    }
}

private const val SEARCH_DEBOUNCE_MS = 500L

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    menu: List<AppBar.AppBarAction>,
    focusRequester: FocusRequester,
) {
    val focusManager = LocalFocusManager.current
    val searchTextStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal)
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = 8.dp)
            .height(56.dp)
            .focusRequester(focusRequester),
        textStyle = searchTextStyle,
        placeholder = { Text(text = stringResource(MR.strings.neiro_browse_search_hint), style = searchTextStyle) },
        leadingIcon = {
            if (query.isEmpty()) {
                Icon(imageVector = MaterialSymbols.Rounded.Search, contentDescription = null)
            } else {
                IconButton(
                    onClick = {
                        onQueryChange("")
                        focusManager.clearFocus()
                    },
                ) {
                    Icon(
                        imageVector = MaterialSymbols.AutoMirroredRounded.ArrowBack,
                        contentDescription = stringResource(MR.strings.action_bar_up_description),
                    )
                }
            }
        },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            onQueryChange("")
                            focusRequester.requestFocus()
                        },
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Close,
                            contentDescription = stringResource(MR.strings.action_reset),
                        )
                    }
                }
                AppBarActions(menu)
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(26.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    )
}
