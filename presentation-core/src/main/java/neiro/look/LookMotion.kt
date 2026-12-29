package neiro.look

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

/** How a look moves: the times and curves, which a screen picks from and never makes up. */
@Immutable
class LookMotion(
    private val slideMs: Int = 260,
    val pages: PageMove = PageMove.BESIDE,
    val sheetMs: Int = 280,
    sheetAwayMs: Int? = 200,
    private val unfoldMs: Int = 240,
    /** What can be done with what is picked takes its place. */
    val pickMs: Int = FOLD_MS,
    private val pickEasing: Easing = LookEasing,
) {
    /** What Material's own parts move with; a sheet rises by it in [sheetMs]. */
    val scheme: MotionScheme = NoBounce(sheetMs, sheetAwayMs)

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

    /** What is uncovered inside a page goes open or shut, and what is under it makes way or comes back. */
    fun <T> unfold(isOpening: Boolean): FiniteAnimationSpec<T> = tween(unfoldTime(isOpening), easing = LookEasing)

    /** The same while a list is built for it: [onMove] gets how much of the way is done, to 1. See [eachFrame]. */
    suspend fun unfold(isOpening: Boolean, onMove: (Float) -> Unit) {
        val millis = unfoldTime(isOpening)
        var spent = 0f
        eachFrame {
            spent += it
            onMove(doneOf(spent, millis))
            spent < millis
        }
    }

    private fun unfoldTime(isOpening: Boolean) = if (isOpening) unfoldMs else FOLD_MS

    /** What isn't among the others any more, and what is new among them, once that is gone. */
    val goes: FiniteAnimationSpec<Float> = tween(GOES_MS, easing = LinearEasing)
    val comes: FiniteAnimationSpec<Float> = tween(90, delayMillis = GOES_MS, easing = LinearEasing)

    /** What can be done with what is picked takes its place, or gives it back. */
    fun <T> pick(isOn: Boolean): FiniteAnimationSpec<T> =
        tween(if (isOn) pickMs else minOf(pickMs, FOLD_MS), easing = pickEasing)

    /** One thing is there in place of another. */
    val swap: FiniteAnimationSpec<Float> = tween(SWAP_MS, easing = LinearEasing)

    companion object {
        const val GOES_MS = 60

        /** A tab's page, off the next one. */
        const val PAGE_MS = 60f

        /** The status bar, once the reader has slid in under it. */
        const val BARS_MS = 120L
        private const val FOLD_MS = 160

        /** A menu is uncovered. */
        const val UNCOVER_MS = 160

        /** A line is drawn round or under what opens; a dialog opens from its cut. */
        const val DRAW_MS = 200

        /** A page is cut apart. */
        const val CUT_MS = 200

        /** A menu or a dialog fades away. */
        const val AWAY_MS = 120

        /** A header, a colour or a heart is there in place of another. */
        const val SWAP_MS = 90

        /** What is read or downloaded fills up to where it is now. */
        const val FILL_MS = 260

        /** A tick is drawn at the end of a download. */
        const val TICK_MS = 180

        /** A new tick is in the accent. */
        const val TICK_STAYS_MS = 420L

        /** The line rings out, once it is plucked. */
        const val RING_MS = 360
    }
}

/**
 * Material's scheme with times in place of its springs, which go past their place. A sheet comes with [defaultSpatialSpec]
 * and goes with [fastEffectsSpec]: Android's own without [awayMs].
 */
private class NoBounce(sheetMs: Int, awayMs: Int?) : MotionScheme by MotionScheme.standard() {
    private val sheet = tween<Any>(sheetMs, easing = LookEasing)
    private val small = tween<Any>(SMALL_MS, easing = LookEasing)
    private val away = awayMs?.let { tween<Any>(it, easing = LeaveEasing) }
        ?: MotionScheme.standard().fastEffectsSpec()

    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = sheet.of()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = sheet.of()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = small.of()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = away.of()

    @Suppress("UNCHECKED_CAST")
    private fun <T> FiniteAnimationSpec<Any>.of() = this as FiniteAnimationSpec<T>

    private companion object {
        const val SMALL_MS = 150
    }
}

/** Off the screen, where nothing slows down. */
private val LeaveEasing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.6f)

/**
 * How a page takes the place of the one before, and goes again: [PageMotion] on the app's pages, and the files in
 * `res/anim` on the reader's window and the WebView's, which say the same.
 */
enum class PageMove(val easing: Easing, val closing: Easing = easing) {
    /** The two lie side by side and move their whole width. */
    BESIDE(CubicBezierEasing(0.35f, 0f, 0.25f, 1f)),

    /** From near its place, over the one before, which stays. */
    OVER(LookEasing, closing = LeaveEasing),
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

/**
 * Calls [step] as [eachFrame] does and draws this again each time, then [atEnd]. Null where animations are off: nothing
 * runs then, and what is drawn has to be as it is in the end.
 */
fun DrawModifierNode.eachDraw(atEnd: suspend () -> Unit = {}, step: (millis: Float) -> Boolean): Job? {
    val scope = node.coroutineScope
    if (scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return null
    return scope.launch {
        eachFrame {
            invalidateDraw()
            step(it)
        }
        atEnd()
    }
}

internal const val FRAME_MS = 1000 / 60f
