package neiro.filters

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.source.model.Filter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.withContext
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Search
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SelectItem
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.TextItem
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.header

/**
 * @param filterAlwaysChanges whether filtering changes what is shown even with the filters it shows.
 * @param onReset puts the source's defaults into the sheet.
 * @param savedFilters names and saves the sheet's filters, beside Filter.
 */
@Composable
fun SourceFilterSheet(
    state: FilterSheetState,
    filterAlwaysChanges: Boolean,
    onDismissRequest: () -> Unit,
    onReset: () -> Unit,
    onFilter: () -> Unit,
    savedFilters: SavedFiltersUi? = null,
    snackbarHostState: SnackbarHostState? = null,
) {
    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        val tree = state.tree ?: return@AdaptiveSheet
        FilterSheet(
            tree = tree,
            state = state,
            filterAlwaysChanges = filterAlwaysChanges,
            onReset = onReset,
            onFilter = {
                onFilter()
                onDismissRequest()
            },
            savedFilters = savedFilters,
            snackbarHostState = snackbarHostState,
        )
    }
}

@Composable
private fun FilterSheet(
    tree: FilterTree,
    state: FilterSheetState,
    filterAlwaysChanges: Boolean,
    onReset: () -> Unit,
    onFilter: () -> Unit,
    savedFilters: SavedFiltersUi?,
    snackbarHostState: SnackbarHostState?,
) {
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    val search = rememberTextFieldState()
    val searchFocused = remember { mutableStateOf(false) }
    val searchActive = remember { derivedStateOf { searchFocused.value || search.text.isNotEmpty() } }
    val hasSearchText by remember { derivedStateOf { search.text.isNotEmpty() } }

    // The ids of the filters shown while only changed ones are, null otherwise. Kept as they were when the view was
    // turned on, so a filter set back to its default stays where the user can still see it
    var changedOnly by rememberSaveable { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(tree) {
        if (changedOnly != null) changedOnly = tree.changed.mapTo(HashSet()) { it.id }.takeIf { it.isNotEmpty() }
    }

    val expansion = rememberSaveable(tree.layout, saver = Expansion.Saver) { Expansion() }
    val narrowed = remember { derivedStateOf { search.text.isNotBlank() || changedOnly != null } }
    LaunchedEffect(expansion, narrowed) {
        snapshotFlow { narrowed.value }.collect {
            if (it) expansion.fading = null else expansion.overrides = emptyMap()
        }
    }
    val rows =
        rememberFilterRows(tree, search, remember { derivedStateOf { changedOnly } }, narrowed, expansion, listState)

    LaunchedEffect(listState) {
        listState.interactionSource.interactions
            .filterIsInstance<DragInteraction.Start>()
            .collect { focusManager.clearFocus() }
    }
    // Back while the keyboard is up only hides it; dropping the focus then lets the next Back close the sheet
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(ime, density) {
        var wasVisible = false
        snapshotFlow { ime.getBottom(density) > 0 }.collect { visible ->
            if (wasVisible && !visible) focusManager.clearFocus()
            wasVisible = visible
        }
    }
    BackHandler(enabled = hasSearchText) { search.clearText() }
    Column {
        Row(
            modifier = Modifier.padding(
                start = SettingsItemsPaddings.Horizontal,
                end = SettingsItemsPaddings.Horizontal,
                top = 16.dp,
                bottom = 8.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            FilterSearchBar(
                state = search,
                onSearch = { focusManager.clearFocus() },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { searchFocused.value = it.isFocused },
            )
            ResetButton(busy = state.busy, onClick = onReset)
            ChangedToggle(
                tree = tree,
                checked = changedOnly != null,
                onCheckedChange = { checked ->
                    changedOnly = if (checked) tree.changed.mapTo(HashSet()) { it.id } else null
                    listState.requestScrollToItem(0)
                },
            )
        }
        Box(
            modifier = Modifier
                .weight(1f, fill = false)
                .heightLock(fill = searchActive),
        ) {
            FilterList(rows = rows, listState = listState, expansion = expansion)
            snackbarHostState?.let {
                SnackbarHost(hostState = it, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
        HorizontalDivider()
        val barModifier = Modifier.padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = 12.dp)
        if (savedFilters != null) {
            SaveFilterBar(state = state, savedFilters = savedFilters, modifier = barModifier) {
                FilterButton(tree = tree, state = state, filterAlwaysChanges = filterAlwaysChanges, onClick = onFilter)
            }
        } else {
            Row(modifier = barModifier.height(IntrinsicSize.Min)) {
                FilterButton(
                    tree = tree,
                    state = state,
                    filterAlwaysChanges = filterAlwaysChanges,
                    onClick = onFilter,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun FilterSearchBar(
    state: TextFieldState,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasText by remember(state) { derivedStateOf { state.text.isNotEmpty() } }
    val focusRequester = remember { FocusRequester() }
    val containerColor = filterSheetRaisedColor()
    TextField(
        state = state,
        modifier = modifier.focusRequester(focusRequester),
        placeholder = {
            Text(
                text = stringResource(MR.strings.neiro_filters_sheet_search_placeholder),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = { Icon(imageVector = MaterialSymbols.Rounded.Search, contentDescription = null) },
        trailingIcon = if (hasText) {
            {
                IconButton(
                    onClick = {
                        state.clearText()
                        focusRequester.requestFocus()
                    },
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Close,
                        contentDescription = stringResource(MR.strings.neiro_filters_sheet_clear_search),
                    )
                }
            }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearch() },
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = containerColor,
            unfocusedContainerColor = containerColor,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun ChangedToggle(tree: FilterTree, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val count = tree.changed.size
    val description = pluralStringResource(MR.plurals.neiro_filters_changed_only, count, count)
    val containerColor = filterSheetRaisedColor()
    BadgedBox(
        badge = {
            if (count > 0) {
                Badge(
                    modifier = Modifier.clearAndSetSemantics {},
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Text(text = if (count > 99) "99+" else count.toString())
                }
            }
        },
    ) {
        FilledTonalIconToggleButton(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = count > 0 || checked,
            modifier = Modifier
                .size(56.dp)
                .semantics { contentDescription = description },
            colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                containerColor = containerColor,
                checkedContainerColor = filterSheetSelectedColor(containerColor),
                checkedContentColor = MaterialTheme.colorScheme.primary,
            ),
        ) {
            Icon(imageVector = MaterialSymbols.Rounded.DoneAll, contentDescription = null)
        }
    }
}

@Composable
private fun ResetButton(busy: Boolean, onClick: () -> Unit) {
    val containerColor = filterSheetRaisedColor()
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(56.dp),
        enabled = !busy,
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = containerColor),
    ) {
        if (rememberDelayedBusy(busy)) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                imageVector = MaterialSymbols.Rounded.Refresh,
                contentDescription = stringResource(MR.strings.neiro_filters_sheet_reset),
            )
        }
    }
}

@Composable
private fun FilterButton(
    tree: FilterTree,
    state: FilterSheetState,
    filterAlwaysChanges: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxHeight(),
        enabled = !state.busy && (filterAlwaysChanges || tree.isUnapplied),
        contentPadding = FilterSheetButtonPadding,
    ) {
        Text(
            text = stringResource(MR.strings.action_filter),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal val FilterSheetButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

/**
 * Whether [busy] has held for a moment, so quick loads don't flash an indicator.
 */
@Composable
internal fun rememberDelayedBusy(busy: Boolean): Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) delay(BUSY_INDICATOR_DELAY_MS)
        shown = busy
    }
    return shown
}

/**
 * The colour of what sits on the sheet, like its search bar and menus. Derived from the sheet's own colour, as the
 * surface container colours are too close together in some themes.
 */
@Composable
@ReadOnlyComposable
internal fun filterSheetRaisedColor(): Color {
    return MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
        .compositeOver(MaterialTheme.colorScheme.surfaceContainerHigh)
}

@Composable
@ReadOnlyComposable
internal fun filterSheetSelectedColor(background: Color): Color {
    return MaterialTheme.colorScheme.primary.copy(alpha = 0.12f).compositeOver(background)
}

/**
 * The rows to show: worked out right away without a search, which keeps opening a group immediate, and in the
 * background with one, keeping the last rows up until the new ones are ready.
 */
@Composable
private fun rememberFilterRows(
    tree: FilterTree,
    search: TextFieldState,
    changedOnly: State<Set<String>?>,
    narrowed: State<Boolean>,
    expansion: Expansion,
    listState: LazyListState,
): State<ShownRows> {
    val listedRows = remember(tree, expansion) {
        derivedStateOf {
            val changed = changedOnly.value
            filterRows(tree.nodes, query = null, changed = changed, isExpanded = expansion.reader(changed != null))
        }
    }
    var searched by remember(tree, expansion) { mutableStateOf<List<FilterRow>?>(null) }
    // Outlives the tree, so a list loaded during a search doesn't scroll back up
    val scrolledFor = remember { mutableStateOf<FilterQuery?>(null) }
    LaunchedEffect(tree, expansion) {
        snapshotFlow {
            val query = FilterQuery.of(search.text) ?: return@snapshotFlow null
            SearchInput(query, changedOnly.value, expansion.expanded, expansion.overrides)
        }
            .collectLatest { input ->
                if (input == null) {
                    searched = null
                    scrolledFor.value = null
                    return@collectLatest
                }
                searched = withContext(Dispatchers.Default) {
                    filterRows(tree.nodes, input.query, input.changed) { id, opened ->
                        input.overrides[id] ?: (opened || id in input.expanded)
                    }
                }
                if (scrolledFor.value != input.query) {
                    scrolledFor.value = input.query
                    listState.requestScrollToItem(0)
                }
            }
    }
    return remember(tree, expansion) {
        derivedStateOf {
            val searchedRows = searched
            val rows = if (searchedRows != null && search.text.isNotBlank()) searchedRows else listedRows.value
            ShownRows(rows, narrowed.value)
        }
    }
}

@Immutable
private data class SearchInput(
    val query: FilterQuery,
    val changed: Set<String>?,
    val expanded: Set<String>,
    val overrides: Map<String, Boolean>,
)

/**
 * @property narrowed whether the rows are narrowed down by a search or to changed filters.
 */
@Immutable
private data class ShownRows(val rows: List<FilterRow>, val narrowed: Boolean)

/**
 * Which groups and sorts are expanded: the user's own choice, and while the list is narrowed down, what they opened
 * or closed on top of what the narrowing opens.
 */
@Stable
private class Expansion(expanded: Set<String> = emptySet()) {
    var expanded by mutableStateOf(expanded)
    var overrides by mutableStateOf(emptyMap<String, Boolean>())

    /**
     * The group or sort the user just opened, whose rows fade in.
     */
    var fading by mutableStateOf<String?>(null)

    fun reader(narrowed: Boolean): (String, Boolean) -> Boolean {
        return if (narrowed) {
            { id, opened -> overrides[id] ?: (opened || id in expanded) }
        } else {
            { id, _ -> id in expanded }
        }
    }

    fun toggle(row: FilterRow.Heading, narrowed: Boolean) {
        val id = row.node.id
        if (narrowed) {
            overrides += id to !row.expanded
        } else {
            fading = id.takeIf { !row.expanded && row.size <= FADE_MAX_ROWS }
            expanded = if (row.expanded) expanded - id else expanded + id
        }
    }

    companion object {
        val Saver = Saver<Expansion, ArrayList<String>>(
            save = { ArrayList(it.expanded) },
            restore = { Expansion(it.toSet()) },
        )
    }
}

@Composable
private fun FilterList(
    rows: State<ShownRows>,
    listState: LazyListState,
    expansion: Expansion,
) {
    val triStateIcons = rememberTriStateIcons()
    val fading = expansion.fading
    LaunchedEffect(fading) {
        if (fading != null) {
            delay(FADE_MS.toLong())
            expansion.fading = null
        }
    }
    LazyColumn(state = listState) {
        val shown = rows.value
        val narrowed = shown.narrowed
        items(items = shown.rows, key = { it.key }, contentType = { it.contentType() }) { row ->
            Box(
                modifier = if (fading != null && row.parentId == fading) {
                    Modifier.animateItem(fadeInSpec = tween(FADE_MS), fadeOutSpec = null, placementSpec = null)
                } else {
                    Modifier
                },
            ) {
                when (row) {
                    is FilterRow.Heading -> FilterHeading(row) { expansion.toggle(row, narrowed) }
                    is FilterRow.Item -> FilterItem(row.node, triStateIcons)
                    is FilterRow.SortOption -> SortOptionItem(row.node, row.index)
                }
            }
        }
        if (narrowed && shown.rows.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = stringResource(MR.strings.no_results_found),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = 32.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun FilterHeading(row: FilterRow.Heading, onToggle: () -> Unit) {
    val state = stringResource(
        if (row.expanded) MR.strings.neiro_filters_sheet_expanded else MR.strings.neiro_filters_sheet_collapsed,
    )
    val action = stringResource(
        if (row.expanded) MR.strings.neiro_filters_sheet_collapse else MR.strings.neiro_filters_sheet_expand,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = action, onClick = onToggle)
            .semantics {
                heading()
                stateDescription = state
            }
            .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = row.node.name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.header,
        )
        Icon(
            imageVector = if (row.expanded) {
                MaterialSymbols.Rounded.KeyboardArrowUp
            } else {
                MaterialSymbols.Rounded.KeyboardArrowDown
            },
            contentDescription = null,
        )
    }
}

@Composable
private fun FilterItem(node: FilterNode, triStateIcons: TriStateIcons) {
    when (node) {
        is HeaderNode -> HeadingItem(node.name)
        is SeparatorNode -> HorizontalDivider()
        is CheckBoxNode -> {
            val checked = node.value
            FilterCheckboxItem(label = node.name, checked = checked) { node.set(!checked) }
        }
        is TriStateNode -> {
            FilterTriStateItem(label = node.name, state = node.value.toTriState(), icons = triStateIcons) {
                node.set(it.toFilterState())
            }
        }
        is TextNode -> TextItem(label = node.name, value = node.value, onChange = node::set)
        is SelectNode -> SelectItem(label = node.name, options = node.values, selectedIndex = node.value) {
            node.set(it)
        }
        is GroupNode, is SortNode -> {}
    }
}

@Composable
private fun SortOptionItem(node: SortNode, index: Int) {
    val selection = node.value
    val ascending = selection?.ascending?.takeIf { selection.index == index }
    FilterSortItem(
        label = node.options[index],
        sortDescending = ascending?.not(),
        onClick = {
            node.set(
                Filter.Sort.Selection(
                    index = index,
                    ascending = if (selection?.index == index) !selection.ascending else selection?.ascending ?: true,
                ),
            )
        },
    )
}

private fun Int.toTriState(): TriState = when (this) {
    Filter.TriState.STATE_INCLUDE -> TriState.ENABLED_IS
    Filter.TriState.STATE_EXCLUDE -> TriState.ENABLED_NOT
    else -> TriState.DISABLED
}

private fun TriState.toFilterState(): Int = when (this) {
    TriState.DISABLED -> Filter.TriState.STATE_IGNORE
    TriState.ENABLED_IS -> Filter.TriState.STATE_INCLUDE
    TriState.ENABLED_NOT -> Filter.TriState.STATE_EXCLUDE
}

private fun FilterRow.contentType(): Int = when (this) {
    is FilterRow.Heading -> 0
    is FilterRow.SortOption -> 1
    is FilterRow.Item -> when (node) {
        is HeaderNode -> 2
        is SeparatorNode -> 3
        is CheckBoxNode -> 4
        is TriStateNode -> 5
        is TextNode -> 6
        is SelectNode -> 7
        else -> 8
    }
}

/**
 * Keeps the layout at least as tall as it has been since the screen last changed size, and as tall as it may be while
 * [fill] holds. Both apply when measuring, so neither costs a recomposition.
 */
@Composable
private fun Modifier.heightLock(fill: State<Boolean>): Modifier {
    val configuration = LocalConfiguration.current
    val tallest = remember(configuration.screenWidthDp, configuration.screenHeightDp) { intArrayOf(0) }
    return layout { measurable, constraints ->
        val minHeight = if (fill.value && constraints.hasBoundedHeight) {
            constraints.maxHeight
        } else {
            tallest[0].coerceIn(constraints.minHeight, constraints.maxHeight)
        }
        val placeable = measurable.measure(constraints.copy(minHeight = minHeight))
        tallest[0] = maxOf(tallest[0], placeable.height)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

private const val FADE_MAX_ROWS = 50
private const val FADE_MS = 220
private const val BUSY_INDICATOR_DELAY_MS = 250L
