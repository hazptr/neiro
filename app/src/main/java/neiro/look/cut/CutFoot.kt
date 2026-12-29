package neiro.look.cut

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import neiro.look.FOOT_SIDE
import neiro.look.Foot
import neiro.look.FootAction
import neiro.look.FootText
import neiro.look.LookMotion
import neiro.look.doneOf
import neiro.look.lookColors
import neiro.look.rememberSince
import kotlin.math.PI
import kotlin.math.sin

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
            Modifier.parts(
                rememberSince(foot.start.active, LookMotion.CUT_MS),
            ).panel(colors.tone, start = foot.isStartInside),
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

/** Makes the gutter beside a panel wider for a moment, [since] ms after the panel changed. */
@Composable
private fun Modifier.parts(since: () -> Float): Modifier {
    val side = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1 else 1
    return graphicsLayer {
        val spent = since()
        if (spent >= LookMotion.CUT_MS) return@graphicsLayer
        val out = 7.dp.toPx() * sin(PI.toFloat() * doneOf(spent, LookMotion.CUT_MS))
        translationX = out * side
    }
}
