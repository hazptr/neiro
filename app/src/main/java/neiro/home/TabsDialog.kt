package neiro.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

/** The bar's tabs in order, then what else can go there. Rows drag into order; More, which holds Settings, stays. */
@Composable
fun TabsDialog(preferences: HomePreferences, onDismissRequest: () -> Unit) {
    val bar = remember { HomeTabs.parse(preferences.tabs.get()) }
    val rows = remember { (bar + (HomeTabs.all - bar.toSet())).toMutableStateList() }
    val shown = remember { bar.toMutableStateList() }
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        rows.add(to.index, rows.removeAt(from.index))
    }
    val moveUp = stringResource(MR.strings.neiro_move_up)
    val moveDown = stringResource(MR.strings.neiro_move_down)
    val arranged = rows.filter { it in shown }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(MR.strings.neiro_tabs)) },
        text = {
            LazyColumn(state = listState) {
                itemsIndexed(rows, key = { _, tab -> HomeTabs.id(tab)!! }) { index, tab ->
                    ReorderableItem(reorderState, key = HomeTabs.id(tab)!!) { isDragging ->
                        val move = { by: Int -> rows.add(index + by, rows.removeAt(index)) }
                        HomeTabRow(
                            tab = tab,
                            shown = tab in shown,
                            canHide = tab != TopLevelRoute.More,
                            isDragging = isDragging,
                            onToggleShown = { if (!shown.remove(tab)) shown.add(tab) },
                            modifier = Modifier
                                .padding(vertical = 2.dp)
                                .semantics {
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
                                            .takeIf { index < rows.lastIndex },
                                    )
                                },
                        )
                    }
                }
            }
        },
        confirmButton = {
            FlowRow {
                if (arranged != HomeTabs.places) {
                    TextButton(
                        onClick = {
                            rows.clear()
                            rows.addAll(HomeTabs.all)
                            shown.clear()
                            shown.addAll(HomeTabs.places)
                        },
                    ) {
                        Text(text = stringResource(MR.strings.action_reset))
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissRequest) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
                TextButton(
                    onClick = {
                        preferences.tabs.set(HomeTabs.save(arranged))
                        onDismissRequest()
                    },
                ) {
                    Text(text = stringResource(MR.strings.action_ok))
                }
            }
        },
    )
}

@Composable
private fun ReorderableCollectionItemScope.HomeTabRow(
    tab: TopLevelRoute,
    shown: Boolean,
    canHide: Boolean,
    isDragging: Boolean,
    onToggleShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (isDragging) {
            MaterialTheme.colorScheme.surfaceContainerHighest
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        shadowElevation = if (isDragging) 4.dp else 0.dp,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.DragHandle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .draggableHandle()
                    .minimumInteractiveComponentSize(),
            )
            Text(
                text = stringResource(HomeTabs.title(tab)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (shown) 1f else 0.38f),
            )
            if (canHide) {
                IconToggleButton(checked = shown, onCheckedChange = { onToggleShown() }) {
                    Icon(
                        imageVector = if (shown) {
                            MaterialSymbols.RoundedFilled.Visibility
                        } else {
                            MaterialSymbols.RoundedFilled.VisibilityOff
                        },
                        contentDescription = stringResource(
                            if (shown) MR.strings.neiro_tab_hide else MR.strings.neiro_tab_show,
                        ),
                    )
                }
            } else {
                Box(Modifier.minimumInteractiveComponentSize())
            }
        }
    }
}
