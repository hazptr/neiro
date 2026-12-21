package neiro.chapters

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.uploads.ChapterUploads
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The title's groups: the One per chapter switch, then each group with its visibility, which drag (by the handle) into
 * the title's order while One per chapter is on. A long press shows only that group, or all of them again.
 */
@Composable
fun GroupListSection(state: ChapterSheetState, actions: ChapterSheetActions) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = state.onePerChapter, role = Role.Switch, onValueChange = actions.onOnePerChapter)
                .heightIn(min = 56.dp)
                .padding(horizontal = SheetInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(MR.strings.neiro_uploads_mode_one),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = state.onePerChapter, onCheckedChange = null)
        }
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
        GroupList(rows, state, actions, modifier = Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun GroupList(
    rows: List<String>,
    state: ChapterSheetState,
    actions: ChapterSheetActions,
    modifier: Modifier = Modifier,
) {
    // The order as dragged; saved when a drag ends, then replaced by the saved one
    val order = remember(rows) { rows.toMutableStateList() }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        order.add(to.index, order.removeAt(from.index))
    }
    val reorderable = state.onePerChapter && order.size > 1
    val haptics = LocalHapticFeedback.current
    val moveUp = stringResource(MR.strings.neiro_move_up)
    val moveDown = stringResource(MR.strings.neiro_move_down)
    val showOnly = stringResource(MR.strings.neiro_show_only)
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        itemsIndexed(order, key = { _, group -> group }) { index, group ->
            ReorderableItem(reorderState, key = group, enabled = reorderable) { isDragging ->
                val visible = group !in state.hiddenGroups
                val move = { by: Int ->
                    order.add(index + by, order.removeAt(index))
                    actions.onGroupOrder(order.toList())
                }
                val soloGroup = { actions.onGroupsHidden(solo(order, state.hiddenGroups, group)) }
                GroupRow(
                    group = group,
                    visible = visible,
                    reorderable = reorderable,
                    isDragging = isDragging,
                    onToggleVisible = {
                        actions.onGroupsHidden(if (visible) state.hiddenGroups + group else state.hiddenGroups - group)
                    },
                    onLongPress = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        soloGroup()
                    },
                    onDragStopped = { actions.onGroupOrder(order.toList()) },
                    modifier = Modifier.semantics {
                        customActions = listOfNotNull(
                            CustomAccessibilityAction(showOnly) {
                                soloGroup()
                                true
                            },
                            CustomAccessibilityAction(moveUp) {
                                move(-1)
                                true
                            }
                                .takeIf { reorderable && index > 0 },
                            CustomAccessibilityAction(moveDown) {
                                move(1)
                                true
                            }
                                .takeIf { reorderable && index < order.lastIndex },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ReorderableCollectionItemScope.GroupRow(
    group: String,
    visible: Boolean,
    reorderable: Boolean,
    isDragging: Boolean,
    onToggleVisible: () -> Unit,
    onLongPress: () -> Unit,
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (reorderable) 0.dp else 8.dp),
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
            Text(
                text = group.ifEmpty { stringResource(MR.strings.unknown) },
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = if (group == ChapterUploads.UNKNOWN) FontStyle.Italic else null,
                modifier = Modifier
                    .weight(1f)
                    .pointerInput(onLongPress) { detectTapGestures(onLongPress = { onLongPress() }) }
                    .padding(vertical = 14.dp)
                    .alpha(if (visible) 1f else DIMMED_ALPHA),
            )
            IconToggleButton(checked = visible, onCheckedChange = { onToggleVisible() }) {
                Icon(
                    imageVector = if (visible) {
                        MaterialSymbols.RoundedFilled.Visibility
                    } else {
                        MaterialSymbols.RoundedFilled.VisibilityOff
                    },
                    contentDescription = stringResource(
                        if (visible) MR.strings.neiro_uploads_hide else MR.strings.neiro_uploads_show,
                    ),
                )
            }
        }
    }
}

private const val DIMMED_ALPHA = 0.38f
