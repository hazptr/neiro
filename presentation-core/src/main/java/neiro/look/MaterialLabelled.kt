package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/** An outlined text field, whose label is always in its edge. */
@Composable
internal fun MaterialLabelled(label: LookLabel, modifier: Modifier, content: @Composable () -> Unit) {
    val style = MaterialTheme.typography.bodySmall
    val colors = lookColors
    val top = with(LocalDensity.current) { style.lineHeight.toDp() / 2 }
    Box(modifier, propagateMinConstraints = true) {
        Box(
            Modifier
                .padding(top = top)
                .fillMaxWidth()
                .border(
                    width = if (label.isLive) 2.dp else 1.dp,
                    color = if (label.isLive) label.color else lerp(colors.panel, colors.ink, 0.48f),
                    shape = RoundedCornerShape(4.dp),
                )
                .heightIn(min = 56.dp)
                .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            content()
        }
        Box {
            label.Draw(style, Modifier.padding(horizontal = 12.dp).background(colors.panel).padding(horizontal = 4.dp))
        }
    }
}

/** A [label] over its [field], which gets all the height there has to be. */
@Composable
internal fun OverField(label: @Composable () -> Unit, modifier: Modifier, field: @Composable () -> Unit) = Layout(
    contents = listOf(label, field),
    modifier = modifier,
) { (labels, fields), constraints ->
    val over = labels.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
    val under = fields.single().measure(constraints.offset(vertical = -over.height))
    layout(under.width, over.height + under.height) {
        over.placeRelative(0, 0)
        under.placeRelative(0, over.height)
    }
}
