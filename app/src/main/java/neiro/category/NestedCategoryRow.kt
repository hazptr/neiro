package neiro.category

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.rounded.Edit
import neiro.look.lookCardItem
import neiro.look.lookSelected
import sh.calvin.reorderable.ReorderableCollectionItemScope
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

private val Radius = 12.dp

/** A child's text size against its parent's, as Material's body medium to body large. */
private const val CHILD_TEXT = 0.875f

/**
 * A category's row, its part of the card [segment] says: a parent and its children share one card, the children
 * smaller under hairlines. A [lifted] row (being dragged) is a card of its own, starting [cardStart] in, its content
 * [contentStart] further. [highlighted] marks the card a dragged row will join.
 */
@Composable
internal fun ReorderableCollectionItemScope.NestedCategoryRow(
    category: Category,
    segment: Segment,
    child: Boolean,
    lifted: Boolean,
    highlighted: Boolean,
    cardStart: Dp,
    contentStart: Dp,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val single = lifted || segment == Segment.Single
    val top by animateDpAsState(if (single || segment == Segment.Top) Radius else 0.dp, label = "top")
    val bottom by animateDpAsState(if (single || segment == Segment.Bottom) Radius else 0.dp, label = "bottom")
    val gap by animateDpAsState(
        if (single || segment == Segment.Bottom) MaterialTheme.padding.small else 0.dp,
        label = "gap",
    )
    val elevation by animateDpAsState(if (lifted) 6.dp else 1.dp, label = "elevation")
    val colors = MaterialTheme.colorScheme
    val color by animateColorAsState(
        if (highlighted) colors.surfaceContainerHighest else colors.surfaceContainerLow,
        label = "color",
    )
    val content: @Composable ColumnScope.() -> Unit = {
        if (child && !lifted) {
            HorizontalDivider(
                thickness = Dp.Hairline,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
        val iconSize = if (child) 20.dp else 24.dp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onRename)
                .padding(start = contentStart)
                .padding(vertical = if (child) 0.dp else MaterialTheme.padding.small)
                .padding(start = MaterialTheme.padding.small, end = MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.DragHandle,
                contentDescription = null,
                modifier = Modifier
                    .padding(MaterialTheme.padding.medium)
                    .size(iconSize)
                    .draggableHandle(),
            )
            val style = LocalTextStyle.current
            Text(
                text = category.name,
                modifier = Modifier.weight(1f),
                style = if (child) style.copy(fontSize = style.fontSize * CHILD_TEXT) else style,
                color = if (child) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current,
            )
            IconButton(onClick = onRename) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Edit,
                    contentDescription = stringResource(MR.strings.action_rename_category),
                    modifier = Modifier.size(iconSize),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Delete,
                    contentDescription = stringResource(MR.strings.action_delete),
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
    val own = Modifier
        .fillMaxWidth()
        .then(if (highlighted) lookSelected() ?: Modifier else Modifier)
        .padding(start = cardStart, bottom = gap)
    if (lookCardItem(own, content)) return
    Surface(
        modifier = Modifier
            .padding(start = cardStart, bottom = gap)
            .fillMaxWidth(),
        shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
        color = color,
        shadowElevation = elevation,
    ) {
        Column(content = content)
    }
}
