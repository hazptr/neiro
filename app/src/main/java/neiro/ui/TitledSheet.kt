package neiro.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Horizontal inset of a [TitledSheet]'s title, for content that lines up with it. */
internal val SheetInset = 24.dp

/** Neiro's bottom sheet: a large title, then [content] below it. [fullHeight] skips the half-open state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitledSheet(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    fullHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(
            SheetValue.Hidden,
            if (fullHeight) FullHeightValues else SheetValue.entries.toSet(),
        ),
    ) {
        Column(modifier) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = SheetInset),
            )
            content()
        }
    }
}

private val FullHeightValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
