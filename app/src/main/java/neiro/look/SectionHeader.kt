package neiro.look

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import tachiyomi.presentation.core.components.material.padding

/** A section title in a list, with an optional trailing part (a label, a button or a menu). */
@Composable
internal fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val own = lookListHeading()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = lookMargin(MaterialTheme.padding.medium), end = MaterialTheme.padding.small)
            .padding(top = MaterialTheme.padding.medium, bottom = MaterialTheme.padding.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = own ?: MaterialTheme.typography.labelLarge,
            color = own?.color ?: MaterialTheme.colorScheme.primary,
        )
        trailing()
    }
}
