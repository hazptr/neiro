package neiro.chapters

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.util.formatChapterNumber
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Block
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.rounded.Group
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.Star
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.grouped
import neiro.uploads.ChapterUploads
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The title's groups: One per chapter or All uploads, then each group with which of the chapters it has, dragged by its
 * handle into the title's order while One per chapter is on, and what they have together. Opens at the group [at].
 */
@Composable
fun GroupListSection(state: ChapterSheetState, actions: ChapterSheetActions, at: String? = null) {
    Column {
        Segmented(
            label = null,
            options = UploadModes,
            selected = state.onePerChapter,
            onSelect = actions.onOnePerChapter,
            modifier = Modifier.padding(horizontal = SheetInset, vertical = 8.dp),
        )
        val rows = state.groupRows ?: return@Column
        if (rows.isEmpty()) {
            Text(
                text = stringResource(MR.strings.no_scanlators_found),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = SheetInset, vertical = 12.dp),
            )
            return@Column
        }
        GroupList(rows, state, actions, at, modifier = Modifier.weight(1f, fill = false))
        Together(state)
    }
}

@Composable
private fun GroupList(
    rows: List<String>,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    at: String?,
    modifier: Modifier = Modifier,
) {
    // The order as dragged; saved when a drag ends, then replaced by the saved one
    val order = remember(rows) { rows.toMutableStateList() }
    val listState = rememberLazyListState(rows.indexOf(at).coerceAtLeast(0))
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        order.add(to.index, order.removeAt(from.index))
    }
    val reorderable = state.onePerChapter && order.size > 1
    val moveUp = stringResource(MR.strings.neiro_move_up)
    val moveDown = stringResource(MR.strings.neiro_move_down)
    LazyColumn(state = listState, modifier = modifier, contentPadding = PaddingValues(horizontal = 12.dp)) {
        itemsIndexed(order, key = { _, group -> group }) { index, group ->
            ReorderableItem(reorderState, key = group, enabled = reorderable) { isDragging ->
                fun move(label: String, by: Int) = CustomAccessibilityAction(label) {
                    order.add(index + by, order.removeAt(index))
                    actions.onGroupOrder(order.toList())
                    true
                }
                GroupRow(
                    group = group,
                    state = state,
                    actions = actions,
                    reorderable = reorderable,
                    color = when {
                        isDragging || group == at -> MaterialTheme.colorScheme.surfaceContainerHighest
                        else -> Color.Transparent
                    },
                    onDragStopped = { actions.onGroupOrder(order.toList()) },
                    modifier = Modifier.semantics {
                        customActions = if (reorderable) {
                            listOfNotNull(
                                if (index > 0) move(moveUp, -1) else null,
                                if (index < order.lastIndex) move(moveDown, 1) else null,
                            )
                        } else {
                            emptyList()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ReorderableCollectionItemScope.GroupRow(
    group: String,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    reorderable: Boolean,
    color: Color,
    onDragStopped: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isOpen by remember { mutableStateOf(false) }
    val key = ChapterUploads.normalized(group)
    val coverage = state.facts?.coverage?.get(key)
    val isHidden = group in state.hiddenGroups
    val name = group.ifEmpty { stringResource(MR.strings.unknown) }
    val facts = listOfNotNull(
        when {
            isHidden && key in state.blocked -> stringResource(MR.strings.neiro_uploads_is_blocked)
            isHidden -> stringResource(MR.strings.neiro_uploads_is_hidden)
            else -> stringResource(MR.strings.neiro_uploads_shows, state.shows[key] ?: 0)
        },
        stringResource(MR.strings.neiro_uploads_is_preferred).takeIf { key in state.preferred },
    )
    Surface(shape = MaterialTheme.shapes.small, color = color, modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClickLabel = stringResource(MR.strings.action_menu_overflow_description),
                    onLongClick = { isOpen = true },
                    onClick = { isOpen = true },
                )
                .heightIn(min = 64.dp)
                .padding(start = if (reorderable) 0.dp else 12.dp),
        ) {
            if (reorderable) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.DragHandle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .draggableHandle(onDragStopped = { onDragStopped() })
                        .minimumInteractiveComponentSize(),
                )
            }
            Column(Modifier.weight(1f).padding(vertical = 8.dp).alpha(if (isHidden) 0.5f else 1f)) {
                Row {
                    Text(
                        text = name,
                        style = appLook.fitted(MaterialTheme.typography.bodyLarge, name),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (coverage != null) {
                        Text(grouped(coverage.chapters), style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (coverage != null) appLook.coverage(coverage.runs, Modifier.fillMaxWidth().padding(vertical = 3.dp))
                Text(
                    text = facts.dotted(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { isOpen = true }) {
                    Icon(
                        MaterialSymbols.Rounded.MoreVert,
                        contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                    )
                }
                GroupMenu(group, state, actions, isOpen) { isOpen = false }
            }
        }
    }
}

@Composable
private fun GroupMenu(
    group: String,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    isOpen: Boolean,
    onDismissRequest: () -> Unit,
) = DropdownMenu(expanded = isOpen, onDismissRequest = onDismissRequest) {
    val key = ChapterUploads.normalized(group)
    val hidden = state.hiddenGroups
    val isBlocked = key in state.blocked
    val isPreferred = key in state.preferred

    @Composable
    fun Item(label: StringResource, icon: ImageVector, onClick: () -> Unit) = DropdownMenuItem(
        text = { Text(stringResource(label)) },
        icon = icon,
        onClick = {
            onDismissRequest()
            onClick()
        },
    )

    if (state.groupsOffered) {
        val label = if (state.showsOnly(
                group,
            )
        ) {
            MR.strings.neiro_uploads_show_all
        } else {
            MR.strings.neiro_uploads_only_this
        }
        Item(label, MaterialSymbols.Rounded.Group) {
            actions.onGroupsHidden(solo(state.groupRows.orEmpty(), hidden, group))
        }
    }
    if (group in hidden) {
        Item(MR.strings.neiro_uploads_show, MaterialSymbols.RoundedFilled.Visibility) {
            actions.onGroupsHidden(hidden - group)
        }
    } else {
        Item(MR.strings.neiro_uploads_hide, MaterialSymbols.RoundedFilled.VisibilityOff) {
            actions.onGroupsHidden(hidden + group)
        }
    }
    // Chapters that name no group are of no use in the lists for every title
    if (group == ChapterUploads.UNKNOWN) return@DropdownMenu
    Item(
        if (isBlocked) MR.strings.neiro_uploads_unblock else MR.strings.neiro_uploads_block,
        MaterialSymbols.Rounded.Block,
    ) { actions.onBlock(group, !isBlocked) }
    Item(
        if (isPreferred) MR.strings.neiro_uploads_unprefer else MR.strings.neiro_uploads_prefer,
        MaterialSymbols.Rounded.Star,
    ) { actions.onPrefer(group, !isPreferred) }
}

/** "Together 117 · Missing 67, 68 · Hidden 69" */
@Composable
private fun Together(state: ChapterSheetState) {
    val facts = state.facts ?: return
    val together = remember(facts, state.hiddenGroups) { facts.together(state.hiddenGroups, ::formatChapterNumber) }
    val parts = listOfNotNull(
        stringResource(MR.strings.neiro_uploads_together, together.chapters),
        together.missing.ifEmpty { null }?.let { stringResource(MR.strings.neiro_uploads_missing, it) },
        together.hidden.ifEmpty { null }?.let { stringResource(MR.strings.neiro_uploads_hidden, it) },
    )
    Text(
        text = parts.dotted(),
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = SheetInset, vertical = 12.dp),
    )
}

private val UploadModes = listOf(MR.strings.neiro_uploads_mode_one to true, MR.strings.neiro_uploads_mode_all to false)
