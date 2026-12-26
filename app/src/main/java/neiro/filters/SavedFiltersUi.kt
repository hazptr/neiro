package neiro.filters

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Bookmark
import mihon.icons.materialsymbols.rounded.BookmarkAdd
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.ContentCopy
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.MoreHoriz
import mihon.icons.materialsymbols.rounded.Star
import mihon.icons.materialsymbols.roundedfilled.Error
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.filters.BrowseFilters.SaveResult
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import mihon.icons.materialsymbols.roundedfilled.Star as FilledStar

/**
 * What the filter sheet saves its filters with.
 *
 * @param sheetQuery the query filtering would search with.
 * @param onDuplicate saves a copy named by the given function for each attempt, counting from 1.
 */
@Immutable
class SavedFiltersUi(
    val savedSearches: List<SavedSearch>,
    val sheetQuery: String?,
    val onSaveToSelected: (name: String, onResult: (SaveResult) -> Unit) -> Unit,
    val onSaveAsNew: (name: String, onResult: (SaveResult) -> Unit) -> Unit,
    val onDuplicate: (nameFor: (attempt: Int) -> String, onResult: (SaveResult) -> Unit) -> Unit,
)

/**
 * The sheet's bottom bar with saving: the name of the saved filters being edited, or of new ones, a button saving the
 * sheet's filters under it, then [filterButton]. While editing, the name also offers to save a copy.
 */
@Composable
fun SaveFilterBar(
    state: FilterSheetState,
    savedFilters: SavedFiltersUi,
    modifier: Modifier = Modifier,
    filterButton: @Composable RowScope.() -> Unit,
) {
    val selected = state.selected
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val nameState = rememberSaveable(selected?.id, saver = TextFieldState.Saver) {
        TextFieldState(selected?.name.orEmpty())
    }
    // The list may not have caught up with a save yet, so a name the store refused counts as taken too
    var refused by remember(selected?.id) { mutableStateOf(emptySet<String>()) }
    // Set by saving a copy, for the copy's name to be ready to type over once it's saved
    var selectName by remember { mutableStateOf(false) }
    LaunchedEffect(selected?.id) {
        if (selectName) {
            selectName = false
            nameState.edit { selection = TextRange(0, length) }
            focusRequester.requestFocus()
        }
    }
    var focused by remember { mutableStateOf(false) }
    val name = nameState.text.trim().toString()
    val names = savedFilters.savedSearches.filter { it.id != selected?.id }.map { it.name } + refused
    val taken = name.isNotEmpty() && names.any { it.equalsIgnoreAsciiCase(name) }
    val currentQuery by rememberUpdatedState(savedFilters.sheetQuery)
    val modified by remember(state) { derivedStateOf { state.isModified(currentQuery) } }
    val canSave = name.isNotEmpty() && !taken && (modified || (selected != null && name != selected.name))
    val onResult = { result: SaveResult -> if (result == SaveResult.NameTaken) refused += name }
    val error = stringResource(MR.strings.neiro_filters_name_taken).takeIf { taken }

    BackHandler(enabled = focused) { focusManager.clearFocus() }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            NameField(
                state = nameState,
                placeholder = stringResource(MR.strings.neiro_filters_new_filter),
                error = error,
                onDone = { focusManager.clearFocus() },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focused = it.hasFocus },
                trailing = if (selected != null) {
                    {
                        val context = LocalContext.current
                        IconButton(
                            onClick = {
                                selectName = true
                                val original = selected.name
                                savedFilters.onDuplicate(
                                    { attempt ->
                                        if (attempt == 1) {
                                            context.stringResource(MR.strings.neiro_filters_copy_name, original)
                                        } else {
                                            context.stringResource(
                                                MR.strings.neiro_filters_copy_name_numbered,
                                                original,
                                                attempt,
                                            )
                                        }
                                    },
                                ) { result -> if (result != SaveResult.Saved) selectName = false }
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.ContentCopy,
                                contentDescription = stringResource(MR.strings.neiro_filters_duplicate),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    null
                },
            )

            val description = if (selected != null) {
                stringResource(MR.strings.neiro_filters_save_edited, selected.name)
            } else {
                stringResource(MR.strings.neiro_filters_save_new)
            }
            FilledTonalIconButton(
                onClick = {
                    focusManager.clearFocus()
                    if (selected != null) {
                        savedFilters.onSaveToSelected(name, onResult)
                    } else {
                        savedFilters.onSaveAsNew(name, onResult)
                    }
                },
                enabled = canSave,
                modifier = Modifier.semantics { contentDescription = description },
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = filterSheetRaisedColor()),
            ) {
                Icon(
                    imageVector = if (selected != null) {
                        MaterialSymbols.Rounded.Bookmark
                    } else {
                        MaterialSymbols.Rounded.BookmarkAdd
                    },
                    contentDescription = null,
                )
            }
            filterButton()
        }
        NameError(error)
    }
}

/**
 * A name edited in place: a borderless title-sized field, underlined, in the error colour when [error] isn't null.
 */
@Composable
private fun NameField(
    state: TextFieldState,
    placeholder: String?,
    error: String?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.titleMedium
    val description = stringResource(MR.strings.name)
    Row(
        modifier = modifier.heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            state = state,
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focused = it.isFocused }
                .semantics {
                    contentDescription = description
                    if (error != null) error(error)
                },
            textStyle = textStyle.copy(color = colors.onSurface),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { onDone() },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(colors.primary),
            decorator = { innerTextField ->
                Column {
                    Box(modifier = Modifier.padding(vertical = 4.dp)) {
                        if (state.text.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                color = colors.onSurfaceVariant,
                                style = textStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                    HorizontalDivider(
                        thickness = if (focused) 2.dp else 1.dp,
                        color = when {
                            error != null -> colors.error
                            focused -> colors.primary
                            else -> colors.outlineVariant
                        },
                    )
                }
            },
        )
        trailing?.invoke(this)
    }
}

@Composable
private fun NameError(error: String?) {
    AnimatedVisibility(visible = error != null) {
        Text(
            text = error.orEmpty(),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The source's listings, to reorder by dragging, and its saved filters, to make the default, hide from the browse
 * screen, rename, edit and delete.
 */
@Composable
fun SavedFiltersSheet(
    listings: List<BrowseListing>,
    savedSearches: List<SavedSearch>,
    partlyRestoredIds: Set<Long>,
    onDismissRequest: () -> Unit,
    onReorder: (List<BrowseListing>) -> Unit,
    onEdit: (SavedSearch) -> Unit,
    onSetHidden: (SavedSearch, hidden: Boolean) -> Unit,
    onSetDefault: (SavedSearch?) -> Unit,
    onRename: (SavedSearch, name: String, onResult: (SaveResult) -> Unit) -> Unit,
    onDelete: (SavedSearch) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    val items = remember { listings.toMutableStateList() }
    val listState = rememberLazyListState()
    val reorderableState = rememberReorderableLazyListState(listState) { from, to ->
        items.add(to.index, items.removeAt(from.index))
    }
    // A change that came in during a drag is taken in once it ends
    LaunchedEffect(listings, reorderableState.isAnyItemDragging) {
        if (!reorderableState.isAnyItemDragging) {
            items.clear()
            items.addAll(listings)
        }
    }

    // The one row whose options are out
    var expanded by remember { mutableStateOf<Long?>(null) }
    val collapse = { expanded = null }

    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        BackHandler(enabled = expanded != null, onBack = collapse)
        // A plain gesture rather than a click, so the whole sheet doesn't become one node for accessibility services
        Box(modifier = Modifier.pointerInput(Unit) { detectTapGestures { collapse() } }) {
            Column {
                Text(
                    text = stringResource(MR.strings.neiro_filters_label),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    itemsIndexed(items, key = { _, it -> it.key }) { index, listing ->
                        ReorderableItem(reorderableState, key = listing.key) { isDragging ->
                            val move = { to: Int ->
                                items.add(to, items.removeAt(index))
                                onReorder(items.toList())
                            }
                            val onMoveUp = if (index > 0) ({ move(index - 1) }) else null
                            val onMoveDown = if (index < items.lastIndex) ({ move(index + 1) }) else null
                            val onDragStopped = { onReorder(items.toList()) }
                            when (listing) {
                                is BrowseListing.Saved -> {
                                    val savedSearch = listing.savedSearch
                                    SavedFiltersListItem(
                                        savedSearch = savedSearch,
                                        isDragging = isDragging,
                                        expanded = expanded == savedSearch.id,
                                        partlyRestored = savedSearch.id in partlyRestoredIds,
                                        onExpandedChange = { expand -> expanded = savedSearch.id.takeIf { expand } },
                                        savedSearches = savedSearches,
                                        onSetHidden = { onSetHidden(savedSearch, !savedSearch.hidden) },
                                        onSetDefault = { onSetDefault(savedSearch.takeIf { !it.isDefault }) },
                                        onRename = { name, onResult -> onRename(savedSearch, name, onResult) },
                                        onEdit = { onEdit(savedSearch) },
                                        onDelete = { onDelete(savedSearch) },
                                        onMoveUp = onMoveUp,
                                        onMoveDown = onMoveDown,
                                        onDragStarted = collapse,
                                        onDragStopped = onDragStopped,
                                    )
                                }
                                BrowseListing.Popular, BrowseListing.Latest -> ListingListItem(
                                    listing = listing,
                                    isDragging = isDragging,
                                    onMoveUp = onMoveUp,
                                    onMoveDown = onMoveDown,
                                    onDragStarted = collapse,
                                    onDragStopped = onDragStopped,
                                )
                            }
                        }
                    }
                }
                // Below the list rather than over it, so an undo snackbar doesn't hide the last row
                SnackbarHost(hostState = snackbarHostState)
            }
        }
    }
}

private val BrowseListing.key: Any
    get() = when (this) {
        BrowseListing.Popular, BrowseListing.Latest -> toString()
        is BrowseListing.Saved -> savedSearch.id
    }

@Composable
private fun ReorderableCollectionItemScope.ListingListItem(
    listing: BrowseListing,
    isDragging: Boolean,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDragStarted: () -> Unit,
    onDragStopped: () -> Unit,
) {
    val moveActions = moveActions(onMoveUp, onMoveDown)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = if (isDragging) 4.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .semantics(mergeDescendants = true) { customActions = moveActions }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.DragHandle,
                contentDescription = null,
                modifier = Modifier
                    .padding(MaterialTheme.padding.medium)
                    .draggableHandle(onDragStarted = { onDragStarted() }, onDragStopped = { onDragStopped() }),
            )
            Icon(
                imageVector = listing.icon,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(18.dp),
            )
            Text(text = listing.label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun moveActions(onMoveUp: (() -> Unit)?, onMoveDown: (() -> Unit)?): List<CustomAccessibilityAction> {
    val moveUpLabel = stringResource(MR.strings.neiro_move_up)
    val moveDownLabel = stringResource(MR.strings.neiro_move_down)
    return listOfNotNull(
        onMoveUp?.let { CustomAccessibilityAction(moveUpLabel) { it().let { true } } },
        onMoveDown?.let { CustomAccessibilityAction(moveDownLabel) { it().let { true } } },
    )
}

/**
 * The name of [savedSearch] edited in place: Done or leaving the field renames it, Back leaves it as it was, and a taken
 * name keeps it open with an error.
 */
@Composable
private fun RenameField(
    savedSearch: SavedSearch,
    savedSearches: List<SavedSearch>,
    onRename: (name: String, onResult: (SaveResult) -> Unit) -> Unit,
    onDone: () -> Unit,
) {
    val state = rememberSaveable(saver = TextFieldState.Saver) {
        TextFieldState(savedSearch.name, TextRange(0, savedSearch.name.length))
    }
    val focusRequester = remember { FocusRequester() }
    var refused by remember { mutableStateOf(emptySet<String>()) }
    var wasFocused by remember { mutableStateOf(false) }
    val name = state.text.trim().toString()
    val taken = name.isNotEmpty() &&
        (savedSearches.filter { it.id != savedSearch.id }.map { it.name } + refused)
            .any { it.equalsIgnoreAsciiCase(name) }
    val commit = {
        if (name.isEmpty() || name == savedSearch.name) {
            onDone()
        } else if (!taken) {
            onRename(name) { result ->
                when (result) {
                    SaveResult.Saved -> onDone()
                    SaveResult.NameTaken -> refused += name
                    SaveResult.Failed -> {}
                }
            }
        }
    }
    val error = stringResource(MR.strings.neiro_filters_name_taken).takeIf { taken }

    BackHandler(onBack = onDone)
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }

    Column {
        NameField(
            state = state,
            placeholder = null,
            error = error,
            onDone = commit,
            modifier = Modifier
                .focusRequester(focusRequester)
                .onFocusChanged {
                    if (wasFocused && !it.hasFocus) commit()
                    wasFocused = it.hasFocus
                },
        )
        NameError(error)
    }
}

@Composable
private fun ReorderableCollectionItemScope.SavedFiltersListItem(
    savedSearch: SavedSearch,
    isDragging: Boolean,
    expanded: Boolean,
    partlyRestored: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    savedSearches: List<SavedSearch>,
    onSetHidden: () -> Unit,
    onSetDefault: () -> Unit,
    onRename: (name: String, onResult: (SaveResult) -> Unit) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDragStarted: () -> Unit,
    onDragStopped: () -> Unit,
) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    val clickLabel =
        stringResource(if (expanded) MR.strings.neiro_sheet_collapse else MR.strings.neiro_filters_rename)
    val colors = MaterialTheme.colorScheme
    val defaultLabel = stringResource(
        if (savedSearch.isDefault) MR.strings.neiro_filters_remove_default else MR.strings.neiro_filters_set_default,
    )
    val hiddenLabel = stringResource(
        if (savedSearch.hidden) MR.strings.neiro_filters_show_chip else MR.strings.neiro_filters_hide_chip,
    )
    val editLabel = stringResource(MR.strings.neiro_filters_edit_filter)
    val deleteLabel = stringResource(MR.strings.action_delete)
    val moveActions = moveActions(onMoveUp, onMoveDown)
    Surface(
        color = colors.surfaceContainerHigh,
        shadowElevation = if (isDragging) 4.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !renaming, onClickLabel = clickLabel) {
                    if (expanded) onExpandedChange(false) else renaming = true
                }
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(editLabel) { onEdit().let { true } },
                        CustomAccessibilityAction(defaultLabel) { onSetDefault().let { true } },
                        CustomAccessibilityAction(hiddenLabel) { onSetHidden().let { true } },
                        CustomAccessibilityAction(deleteLabel) { onDelete().let { true } },
                    ) + moveActions
                }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.DragHandle,
                contentDescription = null,
                modifier = Modifier
                    .padding(MaterialTheme.padding.medium)
                    .draggableHandle(onDragStarted = { onDragStarted() }, onDragStopped = { onDragStopped() }),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 64.dp)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (renaming) {
                    RenameField(
                        savedSearch = savedSearch,
                        savedSearches = savedSearches,
                        onRename = onRename,
                        onDone = { renaming = false },
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = savedSearch.name,
                            modifier = Modifier.weight(1f, fill = false),
                            color = if (savedSearch.hidden) colors.onSurfaceVariant else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (partlyRestored) {
                            Icon(
                                imageVector = MaterialSymbols.RoundedFilled.Error,
                                contentDescription = stringResource(MR.strings.neiro_filters_partly_applied),
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .size(16.dp),
                                tint = colors.error,
                            )
                        }
                        if (savedSearch.hidden) {
                            Icon(
                                imageVector = MaterialSymbols.RoundedFilled.VisibilityOff,
                                contentDescription = stringResource(MR.strings.neiro_filters_hidden),
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .size(16.dp),
                                tint = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onSetDefault) {
                Icon(
                    imageVector = if (savedSearch.isDefault) {
                        MaterialSymbols.RoundedFilled.FilledStar
                    } else {
                        MaterialSymbols.Rounded.Star
                    },
                    contentDescription = defaultLabel,
                    tint = if (savedSearch.isDefault) colors.primary else colors.onSurfaceVariant,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandHorizontally(tween(OPTIONS_ANIMATION_MS), expandFrom = Alignment.End) +
                    fadeIn(tween(OPTIONS_ANIMATION_MS)),
                exit = shrinkHorizontally(tween(OPTIONS_ANIMATION_MS), shrinkTowards = Alignment.End) +
                    fadeOut(tween(OPTIONS_ANIMATION_MS)),
            ) {
                Row(modifier = Modifier.background(filterSheetRaisedColor(), CircleShape)) {
                    SavedFilterOption(
                        icon = MaterialSymbols.Rounded.Delete,
                        label = deleteLabel,
                        onClick = onDelete,
                        onDone = { onExpandedChange(false) },
                    )
                    SavedFilterOption(
                        icon = if (savedSearch.hidden) {
                            MaterialSymbols.RoundedFilled.Visibility
                        } else {
                            MaterialSymbols.RoundedFilled.VisibilityOff
                        },
                        label = hiddenLabel,
                        onClick = onSetHidden,
                        onDone = { onExpandedChange(false) },
                    )
                    SavedFilterOption(
                        icon = MaterialSymbols.Rounded.Edit,
                        label = editLabel,
                        onClick = onEdit,
                        onDone = { onExpandedChange(false) },
                    )
                }
            }
            val optionsState = stringResource(
                if (expanded) MR.strings.neiro_filters_sheet_expanded else MR.strings.neiro_filters_sheet_collapsed,
            )
            IconButton(
                onClick = { onExpandedChange(!expanded) },
                modifier = Modifier.semantics { stateDescription = optionsState },
            ) {
                Crossfade(targetState = expanded, animationSpec = tween(OPTIONS_ANIMATION_MS), label = "options") {
                    Icon(
                        imageVector = if (it) MaterialSymbols.Rounded.Close else MaterialSymbols.Rounded.MoreHoriz,
                        contentDescription = stringResource(MR.strings.neiro_filters_options, savedSearch.name),
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedFilterOption(icon: ImageVector, label: String, onClick: () -> Unit, onDone: () -> Unit) {
    IconButton(
        onClick = {
            onClick()
            onDone()
        },
    ) {
        Icon(imageVector = icon, contentDescription = label)
    }
}

private const val OPTIONS_ANIMATION_MS = 200
