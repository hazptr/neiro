package neiro.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookToast
import neiro.look.reveal
import neiro.look.wholeWords
import neiro.messages.messagesOverThis
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.abs
import kotlin.math.sign

/** Every bar of the app that says something for a while; it can be swiped away to either side and down. */
@Composable
fun SnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier) {
    val current = hostState.currentSnackbarData
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(current) {
        val visuals = current?.visuals ?: return@LaunchedEffect
        delay(visuals.duration.millis(hasAction = visuals.actionLabel != null, accessibility))
        current.dismiss()
    }
    ComesAndGoes(current, modifier.then(messagesOverThis(isThere = current != null))) { data ->
        val visuals = data.visuals
        Toast(
            message = AnnotatedString(visuals.message),
            modifier = Modifier
                .swipeAway(data::dismiss)
                .toastPlace()
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    dismiss {
                        data.dismiss()
                        true
                    }
                },
            action = visuals.actionLabel,
            onAction = data::performAction,
            onClose = if (visuals.withDismissAction) data::dismiss else null,
        )
    }
}

/** Material's times. */
private fun SnackbarDuration.millis(hasAction: Boolean, accessibility: AccessibilityManager?): Long {
    val millis = when (this) {
        SnackbarDuration.Indefinite -> Long.MAX_VALUE
        SnackbarDuration.Long -> 10_000L
        SnackbarDuration.Short -> 4_000L
    }
    return accessibility?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = millis,
        containsIcons = true,
        containsText = true,
        containsControls = hasAction,
    ) ?: millis
}

/** A message's room at the foot of a page. */
@Composable
internal fun Modifier.toastPlace(): Modifier {
    val margin = appLook.margin
    return widthIn(max = TOAST_WIDTH + margin * 2).padding(horizontal = margin, vertical = TOAST_FOOT)
}

/** A [message] for a while with what can be done about it, as the look draws it: as wide as its room, or as its text. */
@Composable
internal fun Toast(
    message: AnnotatedString,
    modifier: Modifier,
    action: String?,
    onAction: () -> Unit,
    onClose: (() -> Unit)?,
    isWide: Boolean = true,
) {
    val colors = lookColors
    val style = lookToast(hasAction = action != null)
    val ink = style.ink.takeOrElse { colors.ink }
    Row(
        modifier
            .then(if (isWide) Modifier.fillMaxWidth() else Modifier)
            .reveal(style.opening)
            .then(style.whole)
            .heightIn(min = 48.dp)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.weight(1f, fill = isWide).fillMaxHeight().then(style.message),
            contentAlignment = Alignment.CenterStart,
        ) {
            // Grows with the text, or one of two lines would fill it
            val over = with(LocalDensity.current) { 6.sp.toDp() }
            Text(
                text = message,
                modifier = Modifier.padding(start = 16.dp, top = over, end = 16.dp, bottom = over),
                color = ink,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (action == null) {
                    4
                } else if (LocalDensity.current.fontScale > 1f) {
                    3
                } else {
                    2
                },
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.fillMaxHeight().then(style.action), verticalAlignment = Alignment.CenterVertically) {
            if (action != null) {
                Box(
                    modifier = Modifier
                        .widthIn(style.actionWidth, 160.dp)
                        .fillMaxHeight()
                        .clickable(role = Role.Button, onClick = onAction)
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val label = MaterialTheme.typography.labelLarge
                    Text(
                        action,
                        color = style.accent.takeOrElse {
                            colors.accent
                        },
                        style = label,
                        maxLines = 2,
                        autoSize = wholeWords(label),
                    )
                }
            }
            if (onClose != null) {
                IconButton(onClick = onClose) {
                    Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.action_close), tint = ink)
                }
            }
        }
    }
}

/** How wide a message gets, and what is left over and under it. */
internal val TOAST_WIDTH = 480.dp
private val TOAST_FOOT = 8.dp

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
