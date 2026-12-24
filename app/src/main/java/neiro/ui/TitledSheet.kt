package neiro.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
        dragHandle = { if (!neiro.look.lookSheetTop(handle = true)) BottomSheetDefaults.DragHandle() },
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

private val FullHeightValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
