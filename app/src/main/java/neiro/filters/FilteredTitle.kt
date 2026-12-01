package neiro.filters

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FilterList
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * A source's name in the global or migration search, marked when its search ran with the source's default saved
 * filters, named [filteredBy].
 */
@Composable
fun FilteredTitle(
    text: String,
    filteredBy: String?,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            modifier = Modifier.weight(1f, fill = false),
            style = style,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (filteredBy != null) {
            Icon(
                imageVector = MaterialSymbols.Rounded.FilterList,
                contentDescription = stringResource(MR.strings.neiro_filters_filtered_by, filteredBy),
                modifier = Modifier
                    .padding(start = MaterialTheme.padding.extraSmall)
                    .size(with(LocalDensity.current) { style.fontSize.toDp() }),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
