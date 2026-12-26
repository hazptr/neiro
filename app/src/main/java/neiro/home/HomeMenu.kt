package neiro.home

import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** What a [HomeMenuBox] offers. */
internal class HomeMenuItem(val label: StringResource, val icon: ImageVector, val onClick: () -> Unit)

/** [content] with the menu of [items] on it, which it opens through the function it's given. */
@Composable
internal fun HomeMenuBox(
    items: List<HomeMenuItem>,
    modifier: Modifier = Modifier,
    content: @Composable (openMenu: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        content { expanded = true }
        HomeMenu(items, expanded) { expanded = false }
    }
}

/** The menu of [items] by itself, under a [title], at what it is in. */
@Composable
internal fun HomeMenu(
    items: List<HomeMenuItem>,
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

/** A tap on a series, read out as [description]; holding it opens its menu. */
@Composable
internal fun Modifier.seriesClick(
    description: String,
    label: String?,
    openMenu: () -> Unit,
    onClick: () -> Unit,
): Modifier {
    val haptic = LocalHapticFeedback.current
    return semantics { contentDescription = description }.combinedClickable(
        role = Role.Button,
        onClickLabel = label,
        onLongClickLabel = stringResource(MR.strings.action_menu_overflow_description),
        onLongClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            openMenu()
        },
        onClick = onClick,
    )
}
