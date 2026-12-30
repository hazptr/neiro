package neiro.look

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** A page's change to the next one, as the look's [move] says. [near] is [PageMove.NEAR] towards the end, in pixels. */
@Immutable
class PageMotion internal constructor(private val move: PageMove, private val toEnd: Int, private val near: Int) {

    fun open(): ContentTransform = when (move) {
        PageMove.BESIDE ->
            slideInHorizontally(slides(PageMove.OPEN_MS)) { it * toEnd } togetherWith
                slideOutHorizontally(slides(PageMove.OPEN_MS)) { -it * toEnd }

        PageMove.OVER ->
            slideInHorizontally(slides(PageMove.OPEN_MS)) { near } + fadeIn(clears()) togetherWith
                // It stays, but no change at all would take it away at once
                fadeOut(tween(PageMove.OPEN_MS), targetAlpha = 1f)
    }

    fun close(): ContentTransform = when (move) {
        PageMove.BESIDE ->
            slideInHorizontally(slides(PageMove.CLOSE_MS, move.closing)) { -it * toEnd } togetherWith
                slideOutHorizontally(slides(PageMove.CLOSE_MS, move.closing)) { it * toEnd }

        PageMove.OVER ->
            EnterTransition.None togetherWith
                slideOutHorizontally(slides(PageMove.CLOSE_MS, move.closing)) { near } +
                fadeOut(clears(after = PageMove.CLOSE_MS - PageMove.CLEAR_MS))
    }

    /** The next of a page's questions, or the one before, takes the place of the one there, which is gone at once. */
    fun step(isNext: Boolean): ContentTransform {
        val from = if (isNext) near else -near
        return ContentTransform(
            targetContentEnter = slideInHorizontally(tween(PageMove.OPEN_MS, easing = LookEasing)) { from } +
                fadeIn(tween(PageMove.OPEN_MS, easing = LookEasing)),
            initialContentExit = ExitTransition.None,
            sizeTransform = null,
        )
    }

    /** In a pane whose pages are so many deep: the deeper one lies above the other. */
    fun within(from: Int, to: Int): ContentTransform =
        (if (to >= from) open() else close()).apply { targetContentZIndex = to.toFloat() }

    private fun slides(millis: Int, easing: Easing = move.easing): FiniteAnimationSpec<IntOffset> =
        tween(millis, easing = easing)

    private fun clears(after: Int = 0): FiniteAnimationSpec<Float> =
        tween(PageMove.CLEAR_MS, delayMillis = after, easing = LinearEasing)
}

/** The look's change of pages here. */
@Composable
fun pageMotion(): PageMotion {
    val move = lookMotion.pages
    val toEnd = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val near = with(LocalDensity.current) { PageMove.NEAR.dp.roundToPx() } * toEnd
    return remember(move, near) { PageMotion(move, toEnd, near) }
}
