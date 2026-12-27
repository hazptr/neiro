package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** A small [app] in this [look], with the ring of the one picked or a thin one, in the colours around it. */
@Composable
internal fun SmallLook(
    look: Look,
    isPicked: Boolean,
    modifier: Modifier,
    isDark: Boolean = isSystemInDarkTheme(),
    app: @Composable () -> Unit,
) {
    val ring = if (isPicked) lookColors.accent else lookColors.rule
    GivenLook(look, isDark) {
        val shape = lookCoverShape(RoundedCornerShape(14.dp))
        // Over the app, which keeps its size as the ring grows
        Box(modifier.clip(shape).background(lookColors.bg).border(if (isPicked) 3.dp else 1.dp, ring, shape)) { app() }
    }
}
