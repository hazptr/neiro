package neiro.look.line

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import neiro.look.LOW_PAGE
import neiro.look.LoadingColors
import neiro.look.LoadingFill
import neiro.look.LoadingMark
import neiro.look.LoadingSign
import neiro.look.LookColors
import neiro.look.LookEasing
import neiro.look.LookMotion.Companion.RING_MS
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.partOf
import neiro.look.reveal
import neiro.look.saidOver
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreenAction
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** The line across the sheet's top, swollen where it is held. */
@Composable
internal fun LineSheetTop() {
    val rule = lookColors.rule
    val millis = lookMotion.sheetMs
    val line = remember(rule, millis) {
        LineAcross(millis, rule, spread = 22.dp, peak = 5.dp, stays = true) { 14.dp.toPx() }
    }
    Spacer(Modifier.fillMaxWidth().height(24.dp).reveal(line))
}

/** How far down the page the line of an empty or loading one is. */
internal const val LINE_STATE_AT = 0.36f

/** The line hanging slack, with what is missing under it. */
@Composable
internal fun LineEmpty(
    message: String,
    actions: List<EmptyScreenAction>?,
    modifier: Modifier,
    content: (@Composable () -> Unit)?,
) {
    val colors = lookColors
    BoxWithConstraints(modifier.fillMaxSize()) {
        val above = if (content != null && maxHeight < LOW_PAGE) 16.dp else maxHeight * LINE_STATE_AT
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(above))
            Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                val sag = 24.dp.toPx()
                val path = Path().apply {
                    line(0f, size.width, 2.dp.toPx(), 3.dp.toPx(), bend = { sag * hang(it / size.width) }) {
                        LineThin.toPx() / 2
                    }
                }
                drawPath(path, colors.rule)
            }
            Text(
                text = message,
                modifier = Modifier.saidOver(content).padding(start = LineMargin, end = LineMargin, top = 20.dp),
                color = colors.ink,
                style = MaterialTheme.typography.bodyMedium,
            )
            content?.let { Box(Modifier.padding(start = LineMargin, end = LineMargin, top = 16.dp)) { it() } }
            if (!actions.isNullOrEmpty()) {
                FlowRow(Modifier.padding(start = LineMargin - 12.dp, end = LineMargin, top = 4.dp, bottom = 32.dp)) {
                    actions.forEach { action ->
                        TextButton(onClick = action.onClick) { Text(stringResource(action.stringRes)) }
                    }
                }
            }
        }
    }
}

/** A string held at both ends: 0 there, 1 in the middle. */
private fun hang(at: Float): Float = sin(PI * at).toFloat()

/** A swell going along the line; a load that is over at once shows nothing. */
@Composable
internal fun LineLoading(modifier: Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(150)
        shown = true
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (!shown) return@BoxWithConstraints
        LoadingSign(Modifier.offset(y = maxHeight * LINE_STATE_AT - 2.dp))
    }
}

/** A swell going along the line, which gets thick from the start as far as it is there. */
internal class LineLoadingMark : LoadingMark() {
    override val width = null
    override val height = 8.dp

    override fun colors(look: LookColors, scheme: ColorScheme) = LoadingColors(look.ink, look.rule)

    override fun DrawScope.draw(time: Long?, fill: LoadingFill, colors: LoadingColors) = fromStart {
        way(fill.share, center.y, colors.done, colors.rest, 4.5.dp)
        if (time != null || fill.known == 0f) travellingSwell(time.partOf(LINE_WORK_MS), center.y, colors.done)
    }
}

/**
 * The line bends under the finger, and rings out when it's let go. Where the page goes up [behind] the clock it comes
 * down from the top edge to the clock's foot first, and hangs from there as from a header.
 */
@Composable
internal fun LinePull(state: PullToRefreshState, refreshing: Boolean, behind: Dp, modifier: Modifier) {
    val colors = lookColors
    val haptic = LocalHapticFeedback.current
    // How deep it was when let go, and the ms since
    var released by remember { mutableFloatStateOf(0f) }
    val ring = remember { Animatable(RING_MS.toFloat()) }
    LaunchedEffect(state) {
        snapshotFlow { state.isAnimating }.distinctUntilChanged().drop(1).collect { letGo ->
            if (!letGo) return@collect
            released = state.distanceFraction
            ring.snapTo(0f)
            ring.animateTo(RING_MS.toFloat(), tween(RING_MS, easing = LinearEasing))
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.distanceFraction >= 1f && !state.isAnimating }.distinctUntilChanged().drop(1).collect {
            if (it) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        }
    }
    Box(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(1.dp)) {
            val t = ring.value
            val ringing = t < RING_MS
            if (!ringing && (state.isAnimating || state.distanceFraction <= 0f || refreshing)) return@Canvas
            fun depth(fraction: Float) = (fraction * PULL.toPx() * 0.35f).coerceAtMost(DEEPEST.toPx())
            fun foot(fraction: Float) = behind.toPx() * (fraction * (PULL / DOWN)).coerceIn(0f, 1f)
            val depth = if (ringing) {
                depth(released) * exp(-t / 110f) * (1 - t / RING_MS) * cos(2 * PI * t / 170f).toFloat()
            } else {
                depth(state.distanceFraction)
            }
            val foot = if (ringing) {
                foot(released) * (1 - LookEasing.transform(((t - UP_FROM) / UP_MS).coerceIn(0f, 1f)))
            } else {
                foot(state.distanceFraction)
            }
            if (abs(depth) < 0.5f && foot < 0.5f) return@Canvas
            // The header comes down with the line
            val cloth = Path().apply {
                moveTo(0f, 0f)
                val steps = 48
                for (i in 0..steps) {
                    lineTo(size.width * i / steps, foot + depth.coerceAtLeast(-foot) * hang(i / steps.toFloat()))
                }
                lineTo(size.width, 0f)
                close()
            }
            drawPath(cloth, colors.bg)
            drawPath(
                Path().apply {
                    line(0f, size.width, foot, 4.dp.toPx(), bend = { depth * hang(it / size.width) }) {
                        LineThin.toPx() / 2 + 0.5.dp.toPx() * hang(it / size.width)
                    }
                },
                colors.ink,
            )
        }
        if (refreshing) {
            TravellingLine(colors.accent, colors.rule, Modifier.fillMaxWidth().height(6.dp).offset(y = (-3).dp))
        }
    }
}

private val PULL = 80.dp * 1.6f
private val DEEPEST = 44.dp

/** How far the finger goes until the line is at the clock's foot, and when it goes back up after it is let go. */
private val DOWN = 24.dp
private const val UP_FROM = 120
private const val UP_MS = 200f
