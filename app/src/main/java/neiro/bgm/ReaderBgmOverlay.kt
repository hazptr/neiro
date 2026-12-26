package neiro.bgm

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The music overlay, one translucent pane in the top corner. With the reader menu open it holds the
 * mute button, always, and a loading spinner slides in below it while a track loads;
 * the pane grows and shrinks around its rows. With the menu hidden only the spinner shows, alone in
 * the corner, and it just fades in and out as a circle.
 *
 * With the menu open the whole pane hangs [GAP] below the reader's top bar. It follows the bar's
 * measured bottom edge ([ReaderBgmBarAnchor]) in the layout pass, so the gap holds through both
 * the slide in and the slide out; a spinner already showing travels with the pane. The button expands above
 * the spinner inside the pane.
 *
 * The pane is drawn behind its rows, not a Surface, and the spinner a plain Box: neither consumes
 * touches, so the reader's tap zones keep working under a spinner with the menu hidden. Only the
 * button takes input, and it exists only while the menu is open.
 */
@Composable
fun BoxScope.ReaderBgmOverlay(
    controller: ReaderBgmController,
    menuVisible: Boolean,
) {
    val state by controller.state.collectAsState()
    val spinner by controller.loadingSpinner.collectAsState()
    val controlsShown = state.available && menuVisible
    val spinnerShown = state.available && spinner

    // Same spec (and so the same default easing) as the bar's slideInVertically/slideOutVertically. A
    // transition, like AnimatedVisibility's, starts in the same frame as the bar; animateFloatAsState
    // would start a frame later and trail it.
    val barProgress by updateTransition(controlsShown, label = "bgmBar").animateFloat(
        transitionSpec = { tween(SLIDE_MS) },
        label = "bgmBarProgress",
    ) { if (it) 1f else 0f }
    val paneAlpha by animateFloatAsState(
        if (controlsShown || spinnerShown) 1f else 0f,
        tween(FADE_MS),
        label = "bgmPane",
    )
    // Joining or leaving the button's pane grows and shrinks; a lone spinner only fades
    val spinnerEnter = if (controlsShown) enter else fadeIn(tween(FADE_MS))
    val spinnerExit = if (controlsShown) exit else fadeOut(tween(FADE_MS))
    val density = LocalDensity.current
    val shownInset = WindowInsets.systemBars
    Column(
        modifier = Modifier
            .align(Alignment.TopEnd)
            // Only the sides: the top inset is part of the offset below
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .offset {
                // Hangs from the bar's measured bottom edge, never above the status bar. barProgress is
                // read only so the pane is placed again on every frame of the slide.
                if (barProgress < 0f) return@offset IntOffset.Zero
                val inset = shownInset.getTop(density)
                IntOffset(0, max(inset.toFloat(), ReaderBgmBarAnchor.bottom).roundToInt() + GAP.roundToPx())
            }
            .padding(end = GAP),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.readerBgmPane { paneAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedVisibility(visible = controlsShown, enter = enter, exit = exit) {
                ReaderBgmMuteButton(muted = state.muted, onToggle = controller::toggleMuted)
            }
            AnimatedVisibility(visible = spinnerShown, enter = spinnerEnter, exit = spinnerExit) {
                ReaderBgmLoadingSpinner()
            }
        }
    }
}

private val enter = fadeIn(tween(FADE_MS)) + expandVertically(tween(SLIDE_MS), Alignment.Top)
private val exit = fadeOut(tween(FADE_MS)) + shrinkVertically(tween(SLIDE_MS), Alignment.Top)

// Mihon's reader app bars: 200 ms slide, 150 ms fade.
private const val SLIDE_MS = 200
private const val FADE_MS = 150

// Gap between the bar and the pane, and between the pane and the side edge: Material's 8 dp step, small
// enough to read as attached to the bar and large enough to stay clear of its edge.
private val GAP = 8.dp
