package neiro.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.util.system.animatorDurationScale
import kotlinx.coroutines.delay

/**
 * A refresh's progress line: primary on a clear track. With animations off in the system the indeterminate one never
 * draws, so it is a still, full line then.
 */
@Composable
internal fun RefreshLineIndicator(reducedMotion: Boolean, modifier: Modifier) {
    if (neiro.look.lookWorkLine(reducedMotion, modifier)) return
    if (reducedMotion) {
        LinearProgressIndicator(
            progress = { 1f },
            modifier = modifier.height(REFRESH_LINE_HEIGHT),
            color = MaterialTheme.colorScheme.primary,
            trackColor = Color.Transparent,
            drawStopIndicator = {},
        )
    } else {
        LinearProgressIndicator(
            modifier = modifier.height(REFRESH_LINE_HEIGHT),
            color = MaterialTheme.colorScheme.primary,
            trackColor = Color.Transparent,
        )
    }
}

/**
 * A refresh's line on a screen: shows [REFRESH_WAIT_MS] after [refreshing] turns on, so a quick
 * refresh shows nothing, and fades in and out.
 */
@Composable
fun RefreshLine(refreshing: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val reducedMotion = remember { context.animatorDurationScale == 0f }
    var shown by remember { mutableStateOf(false) }
    val strength = remember { Animatable(0f) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(REFRESH_WAIT_MS)
            shown = true
            if (reducedMotion) {
                strength.snapTo(
                    1f,
                )
            } else {
                strength.animateTo(1f, tween(REFRESH_IN_MS, easing = LinearEasing))
            }
        } else if (shown) {
            if (reducedMotion) {
                strength.snapTo(
                    0f,
                )
            } else {
                strength.animateTo(0f, tween(REFRESH_OUT_MS, easing = LinearEasing))
            }
            shown = false
        }
    }
    if (!shown) return
    RefreshLineIndicator(
        reducedMotion,
        modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = strength.value },
    )
}

private const val REFRESH_WAIT_MS = 300L
private const val REFRESH_IN_MS = 150
private const val REFRESH_OUT_MS = 200
private val REFRESH_LINE_HEIGHT = 3.dp
