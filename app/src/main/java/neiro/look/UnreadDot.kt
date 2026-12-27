package neiro.look

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** A dot in [color] before what is unread. */
internal fun Modifier.unreadDot(color: Color): Modifier = drawBehind {
    val radius = 4.dp.toPx()
    fromStart { drawCircle(color, radius, Offset(radius, center.y)) }
}.padding(start = 13.dp)
