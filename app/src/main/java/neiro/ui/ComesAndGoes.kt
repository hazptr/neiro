package neiro.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import neiro.look.lookMotion
import neiro.look.lookToastLeaving

/** The [message] there is now: one that takes another's place comes once that is gone. [Toast] itself says how it comes. */
@Composable
internal fun <T : Any> ComesAndGoes(
    message: T?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopStart,
    onGone: () -> Unit = {},
    content: @Composable (T) -> Unit,
) {
    var shown by remember { mutableStateOf(message) }
    val gone = remember { Animatable(0f) }
    val away = lookMotion.scheme.fastEffectsSpec<Float>()
    val latestOnGone by rememberUpdatedState(onGone)
    LaunchedEffect(message) {
        if (message != null && shown == message && gone.value == 0f) return@LaunchedEffect
        if (shown != null) gone.animateTo(1f, away)
        shown = message
        gone.snapTo(0f)
        if (message == null) latestOnGone()
    }
    Box(modifier, alignment) {
        shown?.let { key(it) { Box(lookToastLeaving(gone::value)) { content(it) } } }
    }
}
