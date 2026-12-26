package neiro.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.abs
import kotlin.math.sign
import androidx.compose.material3.SnackbarHost as MaterialSnackbarHost

/** Every bar of the app that says something for a while; it can be swiped away to either side and down. */
@Composable
fun SnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) =
    MaterialSnackbarHost(hostState, modifier) { data -> Bar(data) }

/** Material's, which leaves nothing over and under a text of three lines. */
@Composable
private fun Bar(data: SnackbarData) {
    val visuals = data.visuals
    Snackbar(
        modifier = Modifier.swipeAway(data::dismiss).padding(12.dp),
        action = visuals.actionLabel?.let { label ->
            {
                val colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)
                TextButton(onClick = data::performAction, colors = colors) { Text(label) }
            }
        },
        dismissAction = if (visuals.withDismissAction) {
            {
                IconButton(onClick = data::dismiss) {
                    Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.action_close))
                }
            }
        } else {
            null
        },
    ) {
        // Grows with the text; at the usual size a bar of two lines is as high as Material's
        Text(visuals.message, Modifier.padding(vertical = with(LocalDensity.current) { 6.sp.toDp() }))
    }
}

@Composable
private fun Modifier.swipeAway(onAway: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val at = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    // Outside the layer, which moves
    return pointerInput(onAway) {
        val swipe = Swipe(size.toSize(), fling = 125.dp.toPx())
        val speed = VelocityTracker()
        fun letGo(velocity: Offset) {
            val end = swipe.end(velocity)
            scope.launch {
                at.animateTo(end ?: Offset.Zero)
                if (end != null) onAway()
            }
        }
        detectDragGestures(
            onDragStart = {
                swipe.start()
                speed.resetTracking()
            },
            onDragEnd = { speed.calculateVelocity().let { letGo(Offset(it.x, it.y)) } },
            onDragCancel = { letGo(Offset.Zero) },
        ) { change, by ->
            change.consume()
            speed.addPointerInputChange(change)
            swipe.move(by)
            scope.launch { at.snapTo(swipe.at) }
        }
    }.graphicsLayer {
        translationX = at.value.x
        translationY = at.value.y
        alpha = 1f - maxOf(abs(at.value.x) / size.width, at.value.y / size.height).coerceIn(0f, 1f)
    }
}

/** A finger on something [size]d, which goes along to one side or down, whichever it began with. */
internal class Swipe(private val size: Size, private val fling: Float) {
    var at = Offset.Zero
        private set
    private var isSideways: Boolean? = null

    fun start() {
        at = Offset.Zero
        isSideways = null
    }

    fun move(by: Offset) {
        val sideways = isSideways ?: (abs(by.x) > abs(by.y)).also { isSideways = it }
        at = if (sideways) Offset(at.x + by.x, 0f) else Offset(0f, (at.y + by.y).coerceAtLeast(0f))
    }

    /** Where it goes when let go at [velocity]: off its place, or null for back. */
    fun end(velocity: Offset): Offset? = when {
        isSideways == true && goes(at.x, velocity.x, size.width) -> Offset(size.width * at.x.sign, 0f)
        isSideways == false && goes(at.y, velocity.y, size.height) -> Offset(0f, size.height)
        else -> null
    }

    private fun goes(way: Float, velocity: Float, length: Float): Boolean =
        way != 0f && if (abs(velocity) > fling) velocity.sign == way.sign else abs(way) > length * 0.4f
}
