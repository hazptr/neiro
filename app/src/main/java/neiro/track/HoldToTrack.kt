package neiro.track

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.tachiyomi.data.track.Tracker
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.look.Hold
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * [content] that tracks a series on [trackers] when it is tapped. Holding it opens a menu at the finger with Track
 * privately, which [onTrack] does, on those that have private entries; without any there is no hold. A screen reader does
 * it at once.
 */
@Composable
internal fun HoldToTrack(
    trackers: List<Tracker>,
    onTrack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Hold?) -> Unit,
) {
    val label = privateLabel(trackers)
    // Only while it is down: what isn't touched has no place for a menu
    var finger by remember { mutableStateOf<Offset?>(null) }
    var menu by remember { mutableStateOf<Offset?>(null) }
    var isOpen by remember { mutableStateOf(false) }
    Box(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                finger = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                } finally {
                    finger = null
                }
            }
        },
    ) {
        content(
            label?.let {
                Hold(it) {
                    menu = finger
                    if (menu == null) onTrack() else isOpen = true
                }
            },
        )
        Box(Modifier.absoluteOffset { menu?.round() ?: Offset.Zero.round() }) {
            DropdownMenu(isOpen, onDismissRequest = { isOpen = false }, offset = DpOffset(0.dp, 0.dp)) {
                DropdownMenuItem(
                    text = { Text(label.orEmpty()) },
                    onClick = {
                        isOpen = false
                        onTrack()
                    },
                    icon = MaterialSymbols.RoundedFilled.VisibilityOff,
                )
            }
        }
    }
}

/** Track privately, with the names of those of [trackers] it is for when others are left out; null without any. */
@Composable
private fun privateLabel(trackers: List<Tracker>): String? {
    val on = trackers.filter { it.supportsPrivateTracking }.map { it.name }
    return when (on.size) {
        0 -> null
        trackers.size -> stringResource(MR.strings.neiro_tracking_privately)
        else -> stringResource(
            MR.strings.neiro_tracking_privately_on,
            if (on.size == 2) allOf(on) else on.joinToString(),
        )
    }
}
