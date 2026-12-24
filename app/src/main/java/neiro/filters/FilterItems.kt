package neiro.filters

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.ArrowDownward
import mihon.icons.materialsymbols.rounded.ArrowUpward
import mihon.icons.materialsymbols.rounded.CheckBoxOutlineBlank
import mihon.icons.materialsymbols.roundedfilled.CheckBox
import mihon.icons.materialsymbols.roundedfilled.DisabledByDefault
import neiro.look.Checkbox
import neiro.look.lookFilter
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.SettingsItemsPaddings
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

// The filter sheet's check box, tri-state and sort rows: Mihon's settings rows, plus the state TalkBack reads out

@Composable
internal fun FilterCheckboxItem(label: String, checked: Boolean, onClick: () -> Unit) {
    FilterRowItem(
        label = label,
        widget = { Checkbox(checked = checked, onCheckedChange = null) },
        onClick = onClick,
        semantics = {
            role = Role.Checkbox
            toggleableState = ToggleableState(checked)
        },
    )
}

@Composable
internal fun FilterSortItem(label: String, sortDescending: Boolean?, onClick: () -> Unit) {
    val stateDescription = when (sortDescending) {
        true -> stringResource(MR.strings.neiro_filters_sort_descending)
        false -> stringResource(MR.strings.neiro_filters_sort_ascending)
        null -> null
    }
    FilterRowItem(
        label = label,
        widget = {
            val icon = when (sortDescending) {
                true -> MaterialSymbols.Rounded.ArrowDownward
                false -> MaterialSymbols.Rounded.ArrowUpward
                null -> null
            }
            if (icon != null) {
                Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            } else {
                Spacer(modifier = Modifier.size(24.dp))
            }
        },
        onClick = onClick,
        semantics = { stateDescription?.let { this.stateDescription = it } },
    )
}

/**
 * The icons of [FilterTriStateItem], which a list of many rows shares to build them once.
 */
@Immutable
internal class TriStateIcons(val disabled: Painter, val include: Painter, val exclude: Painter)

@Composable
internal fun rememberTriStateIcons(): TriStateIcons {
    val disabled = rememberVectorPainter(MaterialSymbols.Rounded.CheckBoxOutlineBlank)
    val include = rememberVectorPainter(MaterialSymbols.RoundedFilled.CheckBox)
    val exclude = rememberVectorPainter(MaterialSymbols.RoundedFilled.DisabledByDefault)
    return remember(disabled, include, exclude) { TriStateIcons(disabled, include, exclude) }
}

@Composable
internal fun FilterTriStateItem(
    label: String,
    state: TriState,
    icons: TriStateIcons,
    onClick: (TriState) -> Unit,
) {
    val stateDescription = stringResource(
        when (state) {
            TriState.DISABLED -> MR.strings.neiro_filters_tristate_ignored
            TriState.ENABLED_IS -> MR.strings.neiro_filters_tristate_included
            TriState.ENABLED_NOT -> MR.strings.neiro_filters_tristate_excluded
        },
    )
    Row(
        modifier = Modifier
            .clickable {
                onClick(
                    when (state) {
                        TriState.DISABLED -> TriState.ENABLED_IS
                        TriState.ENABLED_IS -> TriState.ENABLED_NOT
                        TriState.ENABLED_NOT -> TriState.DISABLED
                    },
                )
            }
            .semantics { this.stateDescription = stateDescription }
            .fillMaxWidth()
            .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = SettingsItemsPaddings.Vertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.large),
    ) {
        if (lookFilter(label, state, enabled = true)) return@Row
        Icon(
            painter = when (state) {
                TriState.DISABLED -> icons.disabled
                TriState.ENABLED_IS -> icons.include
                TriState.ENABLED_NOT -> icons.exclude
            },
            contentDescription = null,
            tint = if (state == TriState.DISABLED) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.primary
            },
        )
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun FilterRowItem(
    label: String,
    widget: @Composable RowScope.() -> Unit,
    onClick: () -> Unit,
    semantics: SemanticsPropertyReceiver.() -> Unit,
) {
    Row(
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics(properties = semantics)
            .fillMaxWidth()
            .padding(horizontal = SettingsItemsPaddings.Horizontal, vertical = SettingsItemsPaddings.Vertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        widget(this)
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}
