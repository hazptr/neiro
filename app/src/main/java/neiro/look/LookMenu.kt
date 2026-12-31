package neiro.look

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import tachiyomi.presentation.core.i18n.stringResource

/** What a [LookMenuBox] offers. */
internal class LookMenuItem(val label: StringResource, val icon: ImageVector, val onClick: () -> Unit)

/** [content] with the menu of [items] on it, which it opens through the function it's given. */
@Composable
internal fun LookMenuBox(
    items: List<LookMenuItem>,
    modifier: Modifier = Modifier,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        content { expanded = true }
        LookMenu(items, expanded) { expanded = false }
    }
}

/** The menu of [items] by itself, under a [title], at what it is in. */
@Composable
internal fun LookMenu(
    items: List<LookMenuItem>,
    expanded: Boolean,
    title: StringResource? = null,
    onDismissRequest: () -> Unit,
) = DropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest) {
    title?.let {
        Text(
            text = stringResource(it),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleSmall,
        )
    }
    items.forEach { item ->
        DropdownMenuItem(
            text = { Text(stringResource(item.label)) },
            onClick = {
                onDismissRequest()
                item.onClick()
            },
            icon = item.icon,
        )
    }
}
