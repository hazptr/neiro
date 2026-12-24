package neiro.chapters

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Bookmark
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.rounded.Translate
import neiro.home.HomeGraph
import neiro.look.Switch
import neiro.preview.ChapterLanguageDisplay
import neiro.uploads.ChapterUploads
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/**
 * The quick chips above a series' chapter list, the user's choice of them that apply to the title. Language
 * opens its section of the chapter sheet; the Show filters cycle in place.
 */
@Composable
fun QuickChips(model: ChapterSheetModel, enabled: Boolean) {
    val choice = rememberQuickChipChoice()
    if (choice.enabled.isEmpty()) return
    val (state, actions) = model
    var languagesOpen by rememberSaveable { mutableStateOf(false) }
    val chips = choice.chipsFor(state)
    if (chips.isNotEmpty()) {
        QuickChipRow(
            chips = chips,
            state = state,
            actions = actions,
            onLanguages = { languagesOpen = true },
            enabled = enabled,
            contentPadding = 16.dp,
        )
    }
    if (languagesOpen) {
        ChapterSheet(state, actions, { languagesOpen = false }, setOf(ChapterSheetSection.LANGUAGES))
    }
}

/** [chips] over [state]; the Language chip calls [onLanguages]. */
@Composable
private fun QuickChipRow(
    chips: List<QuickChip>,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    onLanguages: () -> Unit,
    contentPadding: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    ScrollingChipRow(modifier = modifier, contentPadding = contentPadding) {
        chips.forEach { chip ->
            when (chip) {
                QuickChip.UNREAD -> UnreadChip(state, actions, enabled)
                QuickChip.DOWNLOADED -> DownloadedChip(state, actions, enabled)
                QuickChip.BOOKMARKED -> BookmarkedChip(state, actions, enabled)
                QuickChip.LANGUAGE -> LanguageChip(state, enabled, onLanguages)
            }
        }
    }
}

/** The languages shown while some are hidden; filled then. Opens their section. */
@Composable
private fun LanguageChip(state: ChapterSheetState, enabled: Boolean, onClick: () -> Unit) {
    val title = stringResource(QuickChip.LANGUAGE.title)
    val label = state.shownLanguageLabels().joinToString(", ").ifEmpty { title }
    val description = listOf(title, label).distinct().joinToString(", ")
    SheetChip(
        label = label,
        selected = state.languagesFiltered,
        role = Role.DropdownList,
        onClick = onClick,
        enabled = enabled,
        icon = QuickChip.LANGUAGE.icon,
        alwaysShowIcon = true,
        dropdown = true,
        modifier = Modifier.semantics { contentDescription = description },
    )
}

/** Which quick chips show, and their order, with a preview of the row. App-wide; changes apply at once. */
@Composable
fun QuickChipsSheet(onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    val preference = remember { context.metroGraph<HomeGraph>().homePreferences.quickChips }
    val choice = rememberQuickChipChoice()
    val onChange = { changed: QuickChipChoice -> preference.set(changed.encode()) }
    StopsSheet(
        onDismissRequest = onDismissRequest,
        collapsedBody = null,
        header = { TitleRow(title = stringResource(MR.strings.neiro_quick_chips), activeCount = 0) },
        body = {
            Column {
                Preview(choice.shown)
                HorizontalDivider(modifier = Modifier.padding(horizontal = SheetInset, vertical = 8.dp))
                ChipList(choice, onChange, modifier = Modifier.weight(1f, fill = false))
            }
        },
        footer = { hide ->
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (choice.enabled.isNotEmpty()) {
                    TextButton(onClick = { onChange(choice.copy(enabled = emptySet())) }) {
                        Text(text = stringResource(MR.strings.neiro_quick_chips_hide_all))
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = hide) {
                    Text(text = stringResource(MR.strings.neiro_done))
                }
            }
        },
    )
}

/** The row as it looks with [chips], for show: it takes no touch and says nothing to accessibility services. */
@Composable
private fun Preview(chips: List<QuickChip>) {
    Text(
        text = stringResource(MR.strings.neiro_quick_chips_preview),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = SheetInset, end = SheetInset, top = 8.dp),
    )
    if (chips.isEmpty()) {
        Text(
            text = stringResource(MR.strings.neiro_chapters_off),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = SheetInset, vertical = 12.dp),
        )
        return
    }
    QuickChipRow(
        chips = chips,
        state = PreviewState,
        actions = PreviewActions,
        onLanguages = {},
        contentPadding = SheetInset,
        modifier = Modifier
            .clearAndSetSemantics {}
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            },
    )
}

/** Every chip with its switch, dragged into order by the handle. */
@Composable
private fun ChipList(choice: QuickChipChoice, onChange: (QuickChipChoice) -> Unit, modifier: Modifier = Modifier) {
    // The order as dragged; saved when a drag ends, then replaced by the saved one
    val order = remember(choice.order) { choice.order.toMutableStateList() }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        order.add(to.index, order.removeAt(from.index))
    }
    val moveUp = stringResource(MR.strings.neiro_move_up)
    val moveDown = stringResource(MR.strings.neiro_move_down)
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        itemsIndexed(order, key = { _, chip -> chip.id }) { index, chip ->
            ReorderableItem(reorderState, key = chip.id) { isDragging ->
                val move = { by: Int ->
                    order.add(index + by, order.removeAt(index))
                    onChange(choice.withOrder(order.toList()))
                }
                ChipRow(
                    chip = chip,
                    on = chip in choice.enabled,
                    isDragging = isDragging,
                    onToggle = { onChange(choice.withEnabled(chip, it)) },
                    onDragStopped = { onChange(choice.withOrder(order.toList())) },
                    modifier = Modifier.semantics {
                        customActions = listOfNotNull(
                            CustomAccessibilityAction(moveUp) {
                                move(-1)
                                true
                            }
                                .takeIf { index > 0 },
                            CustomAccessibilityAction(moveDown) {
                                move(1)
                                true
                            }
                                .takeIf { index < order.lastIndex },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ReorderableCollectionItemScope.ChipRow(
    chip: QuickChip,
    on: Boolean,
    isDragging: Boolean,
    onToggle: (Boolean) -> Unit,
    onDragStopped: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (isDragging) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shadowElevation = if (isDragging) 4.dp else 0.dp,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(
                imageVector = MaterialSymbols.Rounded.DragHandle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .draggableHandle(onDragStopped = { onDragStopped() })
                    .minimumInteractiveComponentSize(),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .weight(1f)
                    .toggleable(value = on, role = Role.Switch, onValueChange = onToggle)
                    .heightIn(min = 56.dp)
                    .padding(start = 8.dp, end = 8.dp),
            ) {
                Icon(
                    imageVector = chip.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(chip.title),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp),
                )
                Switch(checked = on, onCheckedChange = null)
            }
        }
    }
}

/** The app-wide quick chip choice, following its preference. */
@Composable
internal fun rememberQuickChipChoice(): QuickChipChoice {
    val context = LocalContext.current
    val preference = remember { context.metroGraph<HomeGraph>().homePreferences.quickChips }
    val value by preference.collectAsState()
    return remember(value) { QuickChipChoice.decode(value) }
}

/** The enabled chips' names, or Off. */
@Composable
fun quickChipsSummary(choice: QuickChipChoice): String =
    choice.shown.map {
        stringResource(it.title)
    }.joinToString(", ").ifEmpty { stringResource(MR.strings.neiro_chapters_off) }

private val QuickChip.title: StringResource
    get() = when (this) {
        QuickChip.UNREAD -> MR.strings.action_filter_unread
        QuickChip.LANGUAGE -> MR.strings.neiro_chapter_language
        QuickChip.DOWNLOADED -> MR.strings.label_downloaded
        QuickChip.BOOKMARKED -> MR.strings.action_filter_bookmarked
    }

private val QuickChip.icon: ImageVector
    get() = when (this) {
        QuickChip.UNREAD -> MaterialSymbols.Rounded.Check
        QuickChip.LANGUAGE -> MaterialSymbols.Rounded.Translate
        QuickChip.DOWNLOADED -> MaterialSymbols.Rounded.Download
        QuickChip.BOOKMARKED -> MaterialSymbols.Rounded.Bookmark
    }

/** A title with nothing filtered, sorted by number from the newest, for the chooser's preview. */
private val PreviewState = ChapterSheetState(
    unread = TriState.DISABLED,
    downloaded = TriState.DISABLED,
    downloadedLocked = false,
    bookmarked = TriState.DISABLED,
    languages = emptyList(),
    hiddenLanguages = emptySet(),
    groups = GroupsSummary(ChapterUploads.Mode.ALL_UPLOADS, shown = 0, total = 0),
    groupRows = null,
    hiddenGroups = emptySet(),
    groupsOwnChoice = false,
    sorting = Manga.CHAPTER_SORTING_NUMBER,
    sortDescending = true,
    fromPlace = false,
    displayMode = Manga.CHAPTER_DISPLAY_NAME,
    languageDisplay = ChapterLanguageDisplay.NAME,
    thumbnails = false,
)

private val PreviewActions = ChapterSheetActions(
    onUnread = {},
    onDownloaded = {},
    onBookmarked = {},
    onLanguagesHidden = {},
    onOnePerChapter = {},
    onGroupsHidden = {},
    onGroupOrder = {},
    onGroupsUseDefaults = {},
    onGroupsAsDefault = {},
    onPrefer = { _, _ -> },
    onBlock = { _, _ -> },
    onSort = {},
    onDirection = {},
    onFromPlace = {},
    onDisplayMode = {},
    onLanguageDisplay = {},
    onThumbnails = {},
    onClearFilters = {},
    onReset = {},
    onSetAsDefault = {},
)
