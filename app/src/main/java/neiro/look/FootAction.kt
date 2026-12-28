package neiro.look

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp

/** The room of an action at a side of a [Foot]. */
internal val FOOT_SIDE = 76.dp

/** Over an icon level with the middle of a button 58 high. */
private val FOOT_ICON_TOP = 18.dp

/**
 * The action at the start or the [isEnd] of [foot], [width] wide and as much wider as the screen's corner takes;
 * without one the button has the room. [ground] is behind its icon, for a line that goes by there. A long label is on
 * two lines, on one where the foot [isLow], and smaller where it doesn't fit. [side] is another one where they stand the
 * other way round.
 */
@Composable
internal fun FootAction(
    foot: Foot,
    isEnd: Boolean,
    width: Dp,
    active: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    ground: Color = Color.Unspecified,
    isLow: Boolean = false,
    side: FootSide? = if (isEnd) foot.end else foot.start,
    /** Goes on its icon. */
    inside: Modifier = Modifier,
) {
    if (side == null) return
    val corner = if (isEnd) foot.endCorner else foot.startCorner
    val color = turningColor(if (side.active) active else MaterialTheme.colorScheme.onBackground)
    Box(modifier.width(width + corner)) {
        Column(
            modifier = Modifier
                .combinedClickable(role = Role.Button, onLongClick = side.onLongClick, onClick = side.onClick)
                .width(width + corner)
                .heightIn(min = 56.dp)
                .padding(start = if (isEnd) 0.dp else corner, end = if (isEnd) corner else 0.dp)
                // With a line behind it the icon is level with the button's middle
                .padding(
                    start = 8.dp,
                    end = 8.dp,
                    top = if (ground.isSpecified) FOOT_ICON_TOP else 6.dp,
                    bottom = if (ground.isSpecified) 0.dp else 6.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(
                2.dp,
                if (ground.isSpecified) Alignment.Top else Alignment.CenterVertically,
            ),
        ) {
            Box(
                Modifier
                    .drawBehind { if (ground.isSpecified) drawCircle(ground, size.width / 2 + 5.dp.toPx()) }
                    .then(inside),
            ) {
                Icon(side.icon, contentDescription = null, Modifier.size(22.dp), color)
                if (side.activeIcon !== side.icon) {
                    val filled = rememberTurning(if (side.active) 1f else 0f, lookMotion.swap, ::lerp)
                    val over = Modifier.graphicsLayer { alpha = filled() }.size(22.dp)
                    Icon(side.activeIcon, contentDescription = null, over, color)
                }
            }
            val label = if (isLow) side.label else inLines(side.label)
            val isTwo = '\n' in label
            Text(
                text = label,
                color = color,
                style = if (isTwo) style.copy(lineHeight = 1.15.em) else style,
                autoSize = LargestFirst(
                    style.fontSize * (0.75f / LocalDensity.current.fontScale.coerceAtLeast(1f)),
                    style.fontSize,
                    0.5.sp,
                ),
                textAlign = TextAlign.Center,
                softWrap = false,
                maxLines = if (isTwo) 2 else 1,
                // An ellipsis leaves out the second line where nothing may wrap
                overflow = if (isTwo) TextOverflow.Clip else TextOverflow.Ellipsis,
            )
        }
        side.menu()
    }
}

/** [label] on two lines where one would be cut: "In der Bibliothek". Never within a word, which is made smaller. */
private fun inLines(label: String): String {
    val space = label.lastIndexOf(' ')
    return if (label.length > 12 && space > 0) label.replaceRange(space, space + 1, "\n") else label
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

/** Behind a [Foot] beside the chapters: the page's own color, fading in over it, with no edge towards them. */
@Composable
internal fun Modifier.footGround(): Modifier {
    val bg = lookColors.bg
    return drawBehind {
        val fade = 20.dp.toPx()
        val brush = Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg), -fade, 0f)
        drawRect(brush, Offset(0f, -fade), Size(size.width, fade))
        drawRect(bg)
    }
}
