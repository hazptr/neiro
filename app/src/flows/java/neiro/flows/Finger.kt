package neiro.flows

import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import org.robolectric.util.ReflectionHelpers.ClassParameter.from
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Reads the screen as TalkBack does, and touches it where it says something. */
internal class Finger(private val clock: AppClock) {

    /** Taps what says [words], once it is there and holds still. */
    fun tap(words: String) = touch(place(words, SemanticsActions.OnClick), FRAME)

    /** Taps the button at the end of the row that says [words], which TalkBack has among the row's actions. */
    fun tapEnd(words: String) {
        val (view, _) = place(words, SemanticsActions.OnClick)
        val node = nodes().first { (_, node) -> words in node.words }.second
        val row = node.boundsInWindow
        val half = minOf(row.height, BUTTON * node.layoutInfo.density.density) / 2
        touch(view to Offset(row.right - half, row.center.y), FRAME)
    }

    /** Does what TalkBack offers as [label] on what says [words]. */
    fun act(words: String, label: String) {
        val _ = place(words, SemanticsActions.OnClick)
        val row = nodes().first { (_, node) -> words in node.words }.second
        val _ = row.config[SemanticsActions.CustomActions].first { it.label == label }.action()
        clock.pass(FRAME)
    }

    /** As long as it takes for more than a tap. */
    fun hold(words: String) = touch(place(words, SemanticsActions.OnLongClick), HELD)

    private fun touch(at: Pair<View, Offset>, time: Duration) {
        val (view, place) = at
        val since = SystemClock.uptimeMillis()
        send(view, MotionEvent.ACTION_DOWN, place, since)
        clock.pass(time)
        send(view, MotionEvent.ACTION_UP, place, since)
        clock.pass(FRAME)
    }

    /** Swipes over the middle of the screen, [by] so much of its height; up scrolls on, which is below 0. */
    fun swipe(by: Float) = drag(by) {}

    /** As [swipe], with the finger still there [meanwhile]. */
    fun drag(by: Float, meanwhile: () -> Unit) {
        val view = windows().first().rootView
        val from = Offset(view.width / 2f, view.height * (0.55f - by / 2))
        val since = SystemClock.uptimeMillis()
        send(view, MotionEvent.ACTION_DOWN, from, since)
        repeat(STEPS) {
            clock.pass(STEP)
            send(view, MotionEvent.ACTION_MOVE, from.copy(y = from.y + view.height * by * (it + 1) / STEPS), since)
        }
        // Held at the end, so that the page doesn't go on
        clock.pass(HELD)
        meanwhile()
        send(view, MotionEvent.ACTION_UP, from.copy(y = from.y + view.height * by), since)
        clock.pass(FRAME)
    }

    private fun send(view: View, action: Int, at: Offset, since: Long) {
        val event = MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Where what says [words] and takes [action] is, once it holds still. */
    private fun place(words: String, action: SemanticsPropertyKey<*>): Pair<View, Offset> {
        clock.until(what = { "\"$words\" to touch. The screen says:\n${screen()}" }) {
            val at = item(words, action)?.second?.boundsInWindow ?: return@until false
            clock.pass(STILL)
            at == item(words, action)?.second?.boundsInWindow
        }
        val (root, node) = item(words, action)!!
        return (root as View).rootView to node.boundsInWindow.center
    }

    /** What says [words] and takes [action]. */
    private fun item(words: String, action: SemanticsPropertyKey<*>): Pair<RootForTest, SemanticsNode>? =
        // One that TalkBack reads with what is round it still takes a touch by itself
        // What says just that comes before what says more
        (nodes(isMerged = false) + nodes())
            .filter { (_, node) -> words in node.words && action in node.config }
            .minByOrNull { (_, node) -> if (node.words == words) 0 else 1 }

    /** Writes [text] in the field that says [into], or the one there is. */
    fun write(text: String, into: String) {
        clock.until(what = { "a field \"$into\". The screen says:\n${screen()}" }) { field(into) != null }
        val _ = put(text, field(into)!!)
        clock.pass(FRAME)
    }

    /** Taps what says [words] and has [text] in the field that says [into] before that is drawn, as on a slow phone. */
    fun tapAndWrite(words: String, text: String, into: String) {
        val (view, place) = place(words, SemanticsActions.OnClick)
        val field = field(into)!!
        val since = SystemClock.uptimeMillis()
        send(view, MotionEvent.ACTION_DOWN, place, since)
        clock.pass(FRAME)
        send(view, MotionEvent.ACTION_UP, place, since)
        val _ = put(text, field)
        clock.pass(FRAME)
    }

    /** As a keyboard that corrects a word to [text] with its own key. */
    fun writeAndGoOn(text: String, into: String) {
        val field = field(into)!!
        val _ = put(text, field)
        val _ = field.config[SemanticsActions.OnImeAction].action!!()
        clock.pass(FRAME)
    }

    private fun field(into: String): SemanticsNode? =
        nodes().map { it.second }.firstOrNull { SemanticsActions.SetText in it.config && into in it.words }

    private fun put(text: String, into: SemanticsNode) =
        into.config[SemanticsActions.SetText].action!!(AnnotatedString(text))

    /** Whether the screen says [words] now. */
    fun says(words: String): Boolean = find(words).any()

    /** How far down what says [words] is, in pixels: by itself, also where TalkBack reads it with what is round it. */
    fun height(words: String): Float =
        nodes(isMerged = false).first { (_, node) -> words in node.words }.second.boundsInWindow.top

    /** Where what says [words] first begins. */
    fun corner(words: String): Offset = find(words).first().second.boundsInWindow.topLeft

    /** The middle of the cover in a list that says [title]. */
    fun cover(title: String): Offset = item(title, SemanticsActions.OnClick)!!.second.boundsInWindow
        .run { Offset(center.x, top + width * 0.7f) }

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

    /** Whether the clock and the icons beside it are dark, as the window on top has them. */
    fun hasDarkClock(): Boolean =
        windows().first().windowInsetsController!!.systemBarsAppearance and APPEARANCE_LIGHT_STATUS_BARS != 0

    /** All the screen says, a line for each thing. */
    fun screen(): String = nodes().map { (_, node) -> node.words }.filter { it.isNotEmpty() }.joinToString("\n")

    private fun find(words: String) = nodes().filter { (_, node) -> words in node.words }

    /** Those with anything in them, the one on top first. */
    private fun windows(): Sequence<View> {
        val all = WindowInspector.getGlobalWindowViews().asReversed().filter { it.isAttachedToWindow }
        focus(all.firstOrNull { !it.isOutOfFocus })
        return all.asSequence().filter { window -> window.all().any { it is RootForTest } }
    }

    private var inFocus: View? = null

    /** The app isn't on the screen any more. */
    fun leave() = focus(null)

    /** As Android does with the window on top. */
    private fun focus(window: View?) {
        if (window === inFocus) return
        inFocus?.takeIf { it.isAttachedToWindow }?.let { tell(it, false) }
        inFocus = window
        window?.let { tell(it, true) }
        clock.settle()
    }

    private fun tell(window: View, hasFocus: Boolean) {
        val root = callInstanceMethod<Any>(window, "getViewRootImpl")
        callInstanceMethod<Unit>(root, "windowFocusChanged", from(Boolean::class.javaPrimitiveType, hasFocus))
    }

    private val View.isOutOfFocus: Boolean
        get() = (layoutParams as? WindowManager.LayoutParams)
            ?.let { it.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0 } != false

    /** What can be seen of the window on top. */
    private fun nodes(isMerged: Boolean = true): Sequence<Pair<RootForTest, SemanticsNode>> {
        val window = windows().firstOrNull() ?: return emptySequence()
        return window.all().filterIsInstance<RootForTest>().flatMap { root ->
            val top = root.semanticsOwner.run { if (isMerged) rootSemanticsNode else unmergedRootSemanticsNode }
            top.all().map { root to it }
        }.filter { (_, node) -> !node.boundsInRoot.isEmpty }
    }

    private val SemanticsNode.words: String
        get() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            .plus(config.getOrNull(SemanticsProperties.Text).orEmpty())
            .plus(listOfNotNull(config.getOrNull(SemanticsProperties.EditableText))).joinToString(" ")

    private fun SemanticsNode.all(): Sequence<SemanticsNode> = sequence {
        if (!layoutInfo.isPlaced) return@sequence
        yield(this@all)
        // What is under one that says something else in its place
        if (!config.isClearingSemantics) children.forEach { yieldAll(it.all()) }
    }

    private fun View.all(): Sequence<View> = sequence {
        yield(this@all)
        if (this@all is ViewGroup) for (at in 0..<childCount) yieldAll(getChildAt(at).all())
    }

    private companion object {
        /** Longer than the app takes a second tap for the same one. */
        val STILL = 350.milliseconds
        val FRAME = 50.milliseconds
        val HELD = 800.milliseconds
        val STEP = 16.milliseconds
        const val STEPS = 20

        /** About as wide as the button at the end of a row, in dp. */
        const val BUTTON = 64
    }
}
