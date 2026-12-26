package neiro.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.R
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import neiro.look.lookSheetTop

/** Horizontal inset of a [TitledSheet]'s title, for content that lines up with it. */
internal val SheetInset = 24.dp

/**
 * Neiro's bottom sheet: a large title, [action] at its end, then [content] below it. [fullHeight] skips the half-open
 * state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitledSheet(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    fullHeight: Boolean = false,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(
            SheetValue.Hidden,
            if (fullHeight) FullHeightValues else SheetValue.entries.toSet(),
        ),
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { SheetHandle() },
    ) {
        Column(modifier) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = SheetInset, end = if (action != null) 12.dp else SheetInset),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                action?.invoke()
            }
            content()
        }
    }
}

/** The look's own or Material's, under the name TalkBack has for the place that opens the sheet fully or closes it. */
@Composable
internal fun SheetHandle() {
    val name = stringResource(R.string.m3c_bottom_sheet_drag_handle_description)
    Box(Modifier.clearAndSetSemantics { contentDescription = name }) {
        if (!lookSheetTop()) BottomSheetDefaults.DragHandle()
    }
}

private val FullHeightValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
