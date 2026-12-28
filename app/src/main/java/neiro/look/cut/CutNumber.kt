package neiro.look.cut

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import neiro.look.ChapterNumber
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.rememberTurning
import neiro.look.turningColor

/** The number is the row's picture: large, on the series' colour where reading goes on, with how far along the foot. */
@Composable
internal fun CutNumber(number: ChapterNumber) {
    val colors = lookColors
    Box(
        modifier = Modifier
            .width(62.dp)
            .height(44.dp)
            .then(if (number.isHere) Modifier.panel(number.container) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val text = number.text
        if (text == null) {
            if (!number.isHere) Spacer(Modifier.size(30.dp, 26.dp).panelFrame(colors.rule))
            return@Box
        }
        val size = when (text.length) {
            in 0..3 -> 30
            4 -> 24
            5 -> 20
            else -> 15
        }
        Text(
            text = text,
            modifier = Modifier.clearAndSetSemantics {},
            color = if (number.isHere) {
                number.content
            } else {
                turningColor(
                    if (number.isQuiet) colors.done else colors.ink,
                )
            },
            style = CutType.number.sized(
                size.sp,
            ).copy(fontWeight = if (number.isQuiet) CutType.Body else CutType.Heavy),
            maxLines = 1,
            softWrap = false,
        )
        if (number.isHere && number.share > 0f) {
            val share = rememberTurning(number.share, lookMotion.slide(), ::lerp)
            Spacer(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(5.dp)
                    .splitBar(share, colors.ink, number.content.copy(alpha = 0.35f)),
            )
        }
    }
}
