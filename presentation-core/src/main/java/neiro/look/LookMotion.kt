package neiro.look

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.currentCoroutineContext

/** How a look moves: the times and curves, which a screen picks from and never makes up. */
@Immutable
class LookMotion(private val slideMs: Int = 260, val pages: PageMove = PageMove.BESIDE) {
    /** A mark goes along its line to another place, and what changes place with it. */
    fun <T> slide(): FiniteAnimationSpec<T> = tween(slideMs, easing = LookEasing)

    /** How much of a [slide] is left to do, 1 to 0, [millis] after its start. */
    fun slideLeft(millis: Float): Float = 1 - LookEasing.transform((millis / slideMs).coerceIn(0f, 1f))

    /** A [slide] [from] here [to] there while pages are built: see [eachFrame]. */
    suspend fun slide(from: Float, to: Float, onMove: (Float) -> Unit) {
        var spent = 0f
        eachFrame { millis ->
            spent += millis
            val left = slideLeft(spent)
            onMove(lerp(to, from, left))
            left > 0f
        }
    }

    /** What isn't among the others any more, and what is new among them, once that is gone. */
    val goes: FiniteAnimationSpec<Float> = tween(GOES_MS, easing = LinearEasing)
    val comes: FiniteAnimationSpec<Float> = tween(90, delayMillis = GOES_MS, easing = LinearEasing)

    /** A tab's page, off the next one. */
    val pageMs = 60f

    /** The status bar, once the reader has slid in under it. */
    val barsMs = 120L

    private companion object {
        const val GOES_MS = 60
    }
}

/**
 * How a page takes the place of the one before, and goes again: [PageMotion] on the app's pages, and the files in
 * `res/anim` on the reader's window and the WebView's, which say the same.
 */
enum class PageMove(val easing: Easing) {
    /** The two lie side by side and move their whole width. */
    BESIDE(CubicBezierEasing(0.35f, 0f, 0.25f, 1f)),

    /** From near its place, over the one before, which stays. */
    OVER(LookEasing),
    ;

    companion object {
        const val OPEN_MS = 240
        const val CLOSE_MS = 200

        /** [OVER]: how far from its place it starts, in dp, and how long it can be seen through. */
        const val NEAR = 48
        const val CLEAR_MS = 50
    }
}

/** The look's times and curves here. */
val lookMotion: LookMotion
    @Composable get() = LocalLook.current.style.motion

/**
 * Calls [step] in every frame until it returns false, with the milliseconds since the one before: without end when
 * animations are off. A frame held up by a page being built counts as two, so nothing is jumped over.
 */
suspend fun eachFrame(step: (millis: Float) -> Boolean) {
    val scale = currentCoroutineContext()[MotionDurationScale]
    var last = 0L
    do {
        val goesOn = withFrameNanos { now ->
            val millis = if (last == 0L) FRAME_MS else ((now - last) / 1e6f).coerceAtMost(FRAME_MS * 2)
            last = now
            step(millis / (scale?.scaleFactor ?: 1f))
        }
    } while (goesOn)
}

private const val FRAME_MS = 1000 / 60f
