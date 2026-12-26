package neiro.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.history.HistoryUiModel
import eu.kanade.tachiyomi.ui.history.HistoryViewModel
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.FlipToBack
import mihon.icons.materialsymbols.rounded.SelectAll
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.selectedBackground

/** What History's rows need to be picked: the selection and the series listed, in order. */
internal class HistoryPicking(val selection: HistorySelection, val listed: List<Long>)

internal val LocalHistoryPicking = compositionLocalOf<HistoryPicking?> { null }

/** History's list, [content], whose rows can be picked. */
@Composable
fun PickingHistory(selection: HistorySelection, history: List<HistoryUiModel>, content: @Composable () -> Unit) {
    val listed = remember(history) { history.series() }
    LaunchedEffect(listed) { selection.keep(listed) }
    BackHandler(enabled = selection.isOn, onBack = selection::clear)
    CompositionLocalProvider(LocalHistoryPicking provides HistoryPicking(selection, listed), content = content)
}

/** The bar while [selection] is on; false without one. In a list of [series] what is picked goes as a whole. */
@Composable
fun historySelectionBar(
    selection: HistorySelection,
    history: List<HistoryUiModel>?,
    onDialog: (HistoryViewModel.Dialog) -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
    series: Boolean = false,
): Boolean {
    if (!selection.isOn) return false
    AppBar(
        title = null,
        actionModeCounter = selection.ids.size,
        onCancelActionMode = selection::clear,
        actionModeActions = {
            AppBarActions(
                listOf(
                    AppBar.Action(
                        title = stringResource(MR.strings.action_select_all),
                        icon = MaterialSymbols.Rounded.SelectAll,
                        onClick = { selection.all(history.orEmpty().series()) },
                    ),
                    AppBar.Action(
                        title = stringResource(MR.strings.action_select_inverse),
                        icon = MaterialSymbols.Rounded.FlipToBack,
                        onClick = { selection.invert(history.orEmpty().series()) },
                    ),
                    AppBar.Action(
                        title = stringResource(MR.strings.action_remove),
                        icon = MaterialSymbols.Rounded.Delete,
                        onClick = {
                            val picked = history.orEmpty().filterIsInstance<HistoryUiModel.Item>().map { it.item }
                                .filter { it.mangaId in selection.ids }
                            onDialog(HistoryViewModel.Dialog.DeleteSelected(picked, series))
                        },
                    ),
                ),
            )
        },
        scrollBehavior = scrollBehavior,
    )
    return true
}

/** Whether rows are being picked: a tap picks then, and nothing else on a row does anything. */
@Composable
fun isPickingHistory(): Boolean = LocalHistoryPicking.current?.selection?.isOn == true

/** The touches of the row of the series [id] in Mihon's own look; [onClick] while none is picked. */
@Composable
fun Modifier.historyRow(id: Long, onClick: () -> Unit): Modifier {
    val pick = rememberPick(id) ?: return combinedClickable(onClick = onClick)
    return selectedBackground(pick.isPicked)
        .semantics { if (pick.isPicked) selected = true }
        .combinedClickable(
            onLongClickLabel = stringResource(MR.strings.neiro_match_select),
            onLongClick = pick.hold,
            onClick = pick.toggle ?: onClick,
        )
}

/** The same for its cover, which leaves a tap to the row while picking. */
@Composable
fun Modifier.historyCover(id: Long, onClick: () -> Unit): Modifier {
    val pick = rememberPick(id)
    if (pick?.toggle != null) return this
    return clip(MaterialTheme.shapes.extraSmall)
        .combinedClickable(role = Role.Button, onLongClick = pick?.hold, onClick = onClick)
}

/** Removes the [picked] rows, or with the box ticked all their series' chapters; of picked [series] always all. */
@Composable
fun RemovePickedDialog(picked: Int, series: Boolean, onDismissRequest: () -> Unit, onRemove: (all: Boolean) -> Unit) {
    var all by remember { mutableStateOf(series) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(
                if (series) {
                    pluralStringResource(MR.plurals.neiro_history_remove_series, picked, picked)
                } else {
                    stringResource(MR.strings.neiro_history_remove, picked)
                },
            )
        },
        text = if (series) {
            null
        } else {
            {
                LabeledCheckbox(
                    label = stringResource(MR.strings.neiro_history_all_chapters),
                    checked = all,
                    onCheckedChange = { all = it },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onRemove(all)
                    onDismissRequest()
                },
            ) {
                Text(stringResource(MR.strings.action_remove))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

/** What the row of the series does: [toggle] on a tap while picking, else null, and [hold] on a long one. */
internal class HistoryPick(val isPicked: Boolean, val toggle: (() -> Unit)?, val hold: () -> Unit)

@Composable
internal fun rememberPick(id: Long): HistoryPick? {
    val picking = LocalHistoryPicking.current ?: return null
    val selection = picking.selection
    return HistoryPick(
        isPicked = id in selection.ids,
        toggle = { selection.toggle(id) }.takeIf { selection.isOn },
        hold = { selection.hold(id, picking.listed) },
    )
}

private fun List<HistoryUiModel>.series(): List<Long> =
    filterIsInstance<HistoryUiModel.Item>().map { it.item.mangaId }
