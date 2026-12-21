package neiro.chapters

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Sort
import mihon.icons.materialsymbols.rounded.Bookmark
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.rounded.Group
import mihon.icons.materialsymbols.rounded.Translate
import neiro.home.HomeGraph
import neiro.preview.ChapterLanguageDisplay
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import neiro.uploads.ChapterUploads
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/** Adds the quick chip row, drawn by [chips], to the series page's chapter list under its header. */
fun quickChipsItem(list: LazyListScope, chips: @Composable () -> Unit) {
    list.item(key = QUICK_CHIPS_KEY, contentType = QUICK_CHIPS_KEY) { chips() }
}

/** Marks the series top bar's filter icon, which opens the chapter sheet, for the feature tour. */
val ChapterFilterTarget: Modifier = Modifier.tourTarget(TourTarget.ChapterFilter)

/**
 * The quick chips above [series]'s chapter list, the user's choice of them that apply to the title. Groups, Sort and
 * Language open their section of the chapter sheet; the Show filters cycle in place. Set through [viewModel].
 */
@Composable
fun QuickChips(viewModel: MangaViewModel, series: MangaViewModel.State.Success) {
    val choice = rememberQuickChipChoice()
    if (choice.enabled.isEmpty()) return
    val (state, actions) = rememberChapterSheetModel(viewModel, series)
    var open by rememberSaveable { mutableStateOf<ChapterSheetSection?>(null) }
    val chips = choice.chipsFor(state)
    if (chips.isNotEmpty()) {
        val solo = soloTourChip(chips)
        QuickChipRow(
            chips = chips,
            state = state,
            actions = actions,
            onOpen = { open = it },
            enabled = !series.isAnySelected,
            contentPadding = 16.dp,
            modifier = Modifier.tourTarget(TourTarget.QuickChips),
            chipModifier = { if (it == solo) Modifier.tourTarget(TourTarget.SoloChip) else Modifier },
        )
    }
    open?.let { section ->
        ChapterSheet(state = state, actions = actions, onDismissRequest = { open = null }, sections = setOf(section))
    }
}

/** [chips] over [state], with [chipModifier] on each; a chip that opens a sheet section passes it to [onOpen]. */
@Composable
private fun QuickChipRow(
    chips: List<QuickChip>,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    onOpen: (ChapterSheetSection) -> Unit,
    contentPadding: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    chipModifier: (QuickChip) -> Modifier = { Modifier },
) {
    ScrollingChipRow(modifier = modifier, contentPadding = contentPadding) {
        chips.forEach { chip ->
            Box(chipModifier(chip)) {
                when (chip) {
                    QuickChip.UNREAD -> UnreadChip(state, actions, enabled)
                    QuickChip.DOWNLOADED -> DownloadedChip(state, actions, enabled)
                    QuickChip.BOOKMARKED -> BookmarkedChip(state, actions, enabled)
                    QuickChip.GROUPS, QuickChip.SORT, QuickChip.LANGUAGE ->
                        SectionChip(chip, state, enabled, onClick = { chip.section?.let(onOpen) })
                }
            }
        }
    }
}

/** A chip that opens [chip]'s sheet section, saying its state tersely; filled while it hides chapters. */
@Composable
private fun SectionChip(chip: QuickChip, state: ChapterSheetState, enabled: Boolean, onClick: () -> Unit) {
    val title = stringResource(chip.title)
    val (label, selected) = when (chip) {
        QuickChip.GROUPS -> {
            val label = when (val groups = GroupsChipLabel.of(state.groups)) {
                GroupsChipLabel.All -> title
                is GroupsChipLabel.Only -> groups.group.ifEmpty { stringResource(MR.strings.unknown) }
                is GroupsChipLabel.Some -> stringResource(
                    MR.strings.neiro_quick_chips_groups_shown,
                    groups.shown,
                    groups.total,
                )
            }
            label to (state.groups.shown < state.groups.total)
        }
        QuickChip.LANGUAGE -> state.shownLanguageLabels().joinToString(", ").ifEmpty { title } to
            state.languagesFiltered
        else -> stringResource(sortModeLabel(state.sorting)) to false
    }
    val description = if (chip == QuickChip.SORT) {
        listOf(title, label, stringResource(sortDirectionLabel(state.sortDescending))).joinToString(", ")
    } else {
        listOf(title, label).distinct().joinToString(", ")
    }
    SheetChip(
        label = label,
        selected = selected,
        role = Role.DropdownList,
        onClick = onClick,
        enabled = enabled,
        icon = if (chip == QuickChip.SORT) sortDirectionIcon(state.sortDescending) else chip.icon,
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
        onOpen = {},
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
        QuickChip.GROUPS -> MR.strings.neiro_chapters_groups
        QuickChip.SORT -> MR.strings.action_sort
        QuickChip.UNREAD -> MR.strings.action_filter_unread
        QuickChip.LANGUAGE -> MR.strings.neiro_chapter_language
        QuickChip.DOWNLOADED -> MR.strings.label_downloaded
        QuickChip.BOOKMARKED -> MR.strings.action_filter_bookmarked
    }

private val QuickChip.icon: ImageVector
    get() = when (this) {
        QuickChip.GROUPS -> MaterialSymbols.Rounded.Group
        QuickChip.SORT -> MaterialSymbols.AutoMirroredRounded.Sort
        QuickChip.UNREAD -> MaterialSymbols.Rounded.Check
        QuickChip.LANGUAGE -> MaterialSymbols.Rounded.Translate
        QuickChip.DOWNLOADED -> MaterialSymbols.Rounded.Download
        QuickChip.BOOKMARKED -> MaterialSymbols.Rounded.Bookmark
    }

private const val QUICK_CHIPS_KEY = "neiro_quick_chips"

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
    onSort = {},
    onDisplayMode = {},
    onLanguageDisplay = {},
    onThumbnails = {},
    onReset = {},
    onSetAsDefault = {},
)
