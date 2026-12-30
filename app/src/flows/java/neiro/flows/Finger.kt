package neiro.flows

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

/** Reads the screen as TalkBack does, and touches it where it says something. */
internal class Finger(private val activity: ComponentActivity, private val clock: AppClock) {

    /** Taps what says [words], once it is there. */
    fun tap(words: String) {
        see(words)
        val (root, node) = find(words).first { (_, node) -> SemanticsActions.OnClick in node.config }
        val at = node.boundsInWindow.center
        val view = (root as View).rootView
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val time = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(time, time, action, at.x, at.y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            clock.settle()
        }
    }

    /** Waits until the screen says [words]. */
    fun see(words: String) = clock.until(what = { "\"$words\". The screen says:\n${screen()}" }) { find(words).any() }

    /** Waits until the screen doesn't say [words] any more. */
    fun seeNo(words: String) =
        clock.until(what = { "gone \"$words\". The screen says:\n${screen()}" }) { find(words).none() }

    fun back() {
        activity.onBackPressedDispatcher.onBackPressed()
        clock.settle()
    }

    /** All the screen says, a line for each thing. */
    fun screen(): String = nodes().map { (_, node) -> node.words }.filter { it.isNotEmpty() }.joinToString("\n")

    private fun find(words: String) = nodes().filter { (_, node) -> words in node.words }

    /** What can be seen of the topmost window with anything in it. */
    private fun nodes(): Sequence<Pair<RootForTest, SemanticsNode>> {
        val roots = WindowInspector.getGlobalWindowViews().asReversed().asSequence()
            .map { window -> window.all().filterIsInstance<RootForTest>().toList() }
            .firstOrNull { it.isNotEmpty() }.orEmpty()
        return roots.asSequence().flatMap { root ->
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
}
