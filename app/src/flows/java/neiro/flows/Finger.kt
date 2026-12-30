package neiro.flows

import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlin.time.Duration.Companion.milliseconds

/** Reads the screen as TalkBack does, and touches it where it says something. */
internal class Finger(private val clock: AppClock) {

    /** Taps what says [words], once it is there and holds still. */
    fun tap(words: String) {
        fun find() = find(words).firstOrNull { (_, node) -> SemanticsActions.OnClick in node.config }
        var before: Rect? = null
        clock.until(what = { "\"$words\" to tap. The screen says:\n${screen()}" }) {
            val now = find()?.second?.boundsInWindow
            (now != null && now == before).also {
                before = now
                if (!it) clock.pass(STILL)
            }
        }
        val (root, node) = find()!!
        val at = node.boundsInWindow.center
        val view = (root as View).rootView
        val since = SystemClock.uptimeMillis()

        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            // With the frame that shows it
            clock.pass(FRAME)
        }
    }

    /** Waits until the screen says [words]. */
    fun see(words: String) = clock.until(what = { "\"$words\". The screen says:\n${screen()}" }) { find(words).any() }

    /** Waits until the screen doesn't say [words] any more. */
    fun seeNo(words: String) =
        clock.until(what = { "gone \"$words\". The screen says:\n${screen()}" }) { find(words).none() }

    /** Android's Back, for the window on top. */
    fun back() {
        val window = windows().first()
        listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { action ->
            window.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_BACK))
            clock.pass(FRAME)
        }
    }

    /** All the screen says, a line for each thing. */
    fun screen(): String = nodes().map { (_, node) -> node.words }.filter { it.isNotEmpty() }.joinToString("\n")

    private fun find(words: String) = nodes().filter { (_, node) -> words in node.words }

    /** Those with anything in them, the one on top first. */
    private fun windows(): Sequence<View> = WindowInspector.getGlobalWindowViews().asReversed().asSequence()
        .filter { window -> window.all().any { it is RootForTest } }

    /** What can be seen of the window on top. */
    private fun nodes(): Sequence<Pair<RootForTest, SemanticsNode>> {
        val window = windows().firstOrNull() ?: return emptySequence()
        return window.all().filterIsInstance<RootForTest>().flatMap { root ->
            root.semanticsOwner.rootSemanticsNode.all().map { root to it }
        }.filter { (_, node) -> !node.boundsInRoot.isEmpty }
    }

    private val SemanticsNode.words: String
        get() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            .plus(config.getOrNull(SemanticsProperties.Text).orEmpty()).joinToString(" ")

    private fun SemanticsNode.all(): Sequence<SemanticsNode> = sequence {
        yield(this@all)
        children.forEach { yieldAll(it.all()) }
    }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (at in 0..<childCount) yieldAll(getChildAt(at).all())
    }

    private companion object {
        val STILL = 100.milliseconds
        val FRAME = 50.milliseconds
    }
}
