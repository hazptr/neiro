package neiro.look

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The room of an action at a side of a [Foot]. */
internal val FOOT_SIDE = 76.dp

/** An action at a side of a [Foot], [width] wide; without one the button has the room. */
@Composable
internal fun FootAction(side: FootSide?, width: Dp, active: Color, style: TextStyle, modifier: Modifier = Modifier) {
    if (side == null) return
    val color = if (side.active) active else MaterialTheme.colorScheme.onBackground
    Box(modifier.width(width)) {
        Column(
            modifier = Modifier
                .combinedClickable(role = Role.Button, onLongClick = side.onLongClick, onClick = side.onClick)
                .width(width)
                .heightIn(min = 56.dp)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Icon(side.icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
            Text(
                text = side.label,
                color = color,
                style = style,
                autoSize = TextAutoSize.StepBased(style.fontSize * 0.75f, style.fontSize, 0.5.sp),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        side.menu()
    }
}

/** What stands where a [Foot] has no button. */
@Composable
internal fun FootText(text: String, modifier: Modifier) = Text(
    text = text,
    modifier = modifier.padding(horizontal = 8.dp),
    style = appLook.fitted(MaterialTheme.typography.titleMedium, text),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)
