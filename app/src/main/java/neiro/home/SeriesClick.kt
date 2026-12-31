package neiro.home

import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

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
