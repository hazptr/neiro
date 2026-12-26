package neiro.look.cut

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import neiro.look.FOOT_SIDE
import neiro.look.Foot
import neiro.look.FootAction
import neiro.look.FootText
import neiro.look.lookColors

/** Three panels from edge to edge, the button in the middle; the one at the chapters leans there too. */
@Composable
internal fun CutFoot(foot: Foot, modifier: Modifier) {
    val colors = lookColors
    val lean = leanOf(56.dp)
    Row(
        modifier = Modifier.background(colors.bg).then(modifier).padding(vertical = 5.dp),
        horizontalArrangement = gutterOf(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FootAction(
            foot,
            false,
            FOOT_SIDE + lean,
            colors.accent,
            CutType.small,
            Modifier.panel(colors.tone, start = foot.isStartInside),
            isLow = true,
        )
        val button = foot.button
        if (button == null) {
            FootText(foot.text, Modifier.weight(1f))
        } else {
            CutMainButton(
                label = button.label,
                number = button.number,
                container = button.container,
                content = button.content,
                onClick = button.onClick,
                modifier = Modifier.weight(1f),
                enabled = button.enabled,
                between = true,
                onLongClick = button.hold?.run,
                onLongClickLabel = button.hold?.label,
            )
        }
        FootAction(
            foot,
            true,
            FOOT_SIDE + lean,
            colors.accent,
            CutType.small,
            Modifier.panel(colors.tone, end = foot.isEndInside),
            isLow = true,
        )
    }
}
