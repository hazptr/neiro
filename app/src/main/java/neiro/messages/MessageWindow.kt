package neiro.messages

import android.app.Activity
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.view.setComposeContent
import neiro.look.TabSeenEffect
import neiro.ui.ComesAndGoes
import neiro.ui.Toast
import neiro.ui.toastPlace
import tachiyomi.core.common.util.system.logcat

/**
 * A window for messages at the foot of [activity], over its sheets and dialogs. As Android's toasts it lets touches
 * through and takes no focus. It is as high as the page's, so a message moves inside it: Android would have the window
 * itself glide after its place. [onGone] is called when a message has gone and none has come.
 */
internal class MessageWindow(val activity: BaseActivity, private val onGone: (MessageWindow) -> Unit) {
    private val decor = activity.window.decorView
    private var text by mutableStateOf<String?>(null)
    private var view: View? = null

    /** What it stands on: over whatever comes, and never down again under someone's eyes, but for the keyboard. */
    private var foot by mutableIntStateOf(0)
    private var bars = 0

    /** How high the keyboard is now, on its way up or down. */
    private var keyboard = 0
    private var isKeyboardMoving = false

    private val follows = ViewTreeObserver.OnPreDrawListener {
        follow()
        true
    }
    private val withKeyboard = object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
        override fun onPrepare(animation: WindowInsetsAnimationCompat) {
            if (animation.isKeyboards()) isKeyboardMoving = true
        }

        override fun onProgress(
            insets: WindowInsetsCompat,
            runningAnimations: List<WindowInsetsAnimationCompat>,
        ): WindowInsetsCompat {
            if (runningAnimations.any { it.isKeyboards() }) {
                keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                follow()
            }
            return insets
        }

        override fun onEnd(animation: WindowInsetsAnimationCompat) {
            if (!animation.isKeyboards()) return
            isKeyboardMoving = false
            follow()
        }

        private fun WindowInsetsAnimationCompat.isKeyboards() = typeMask and WindowInsetsCompat.Type.ime() != 0
    }
    private val staysOnTop = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (!hasFocus && text != null && isCovered()) {
            remove()
            val _ = open()
        }
    }

    val isEmpty get() = text == null

    /** Shows [text] after the one there is, or nothing any more; false if it can't. */
    fun say(text: String?): Boolean {
        this.text = text
        return view != null || text == null || open()
    }

    fun close() {
        text = null
        remove()
    }

    private fun open(): Boolean {
        val new = ComposeView(activity).apply {
            id = View.generateViewId()
            setViewTreeLifecycleOwner(activity)
            setViewTreeViewModelStoreOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            setComposeContent {
                ComesAndGoes(
                    text,
                    Modifier.fillMaxSize().offset { IntOffset(0, -foot) },
                    Alignment.BottomCenter,
                    { onGone(this@MessageWindow) },
                ) {
                    Toast(
                        AnnotatedString(it),
                        Modifier.toastPlace(),
                        action = null,
                        onAction = {},
                        onClose = null,
                        // Over a page of a chapter it covers no more than it has to
                        isWide = activity !is ReaderActivity,
                    )
                }
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // Else it would end over Android's bar
            @Suppress("DEPRECATION")
            new.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
        bars = 0
        follow()
        try {
            activity.windowManager.addView(new, params())
        } catch (e: WindowManager.BadTokenException) {
            logcat(throwable = e) { "No window for a message" }
            new.disposeComposition()
            return false
        }
        view = new
        decor.viewTreeObserver.addOnPreDrawListener(follows)
        decor.viewTreeObserver.addOnWindowFocusChangeListener(staysOnTop)
        ViewCompat.setWindowInsetsAnimationCallback(decor, withKeyboard)
        return true
    }

    private fun remove() {
        val old = view as? ComposeView ?: return
        view = null
        decor.viewTreeObserver.removeOnPreDrawListener(follows)
        decor.viewTreeObserver.removeOnWindowFocusChangeListener(staysOnTop)
        ViewCompat.setWindowInsetsAnimationCallback(decor, null)
        isKeyboardMoving = false
        activity.windowManager.removeViewImmediate(old)
        old.disposeComposition()
    }

    private fun params() = LayoutParams(
        LayoutParams.MATCH_PARENT,
        // Not all of the screen by name: such a window would have a say in the colours of Android's bars
        decor.height,
        // A window of its own, as a dialog's: one that belongs to the page's would be under those
        LayoutParams.TYPE_APPLICATION,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            LayoutParams.FLAG_HARDWARE_ACCELERATED or
            (activity.window.attributes.flags and LayoutParams.FLAG_SECURE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        title = "Message"
        gravity = Gravity.BOTTOM
        softInputMode = LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
    }

    /** The keyboard, the page's bar or Android's, also while that is hidden. */
    private fun follow() {
        val insets = ViewCompat.getRootWindowInsets(decor)
        val android = insets?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        val under = footOf(activity) { true }
        bars = maxOf(bars, android, under)
        if (!isKeyboardMoving) keyboard = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        foot = maxOf(bars, keyboard)
    }

    /** Whether a dialog or a sheet has opened since. */
    private fun isCovered(): Boolean = WindowInspector.getGlobalWindowViews()
        .takeLastWhile { it !== view }
        .any { (it.layoutParams as? LayoutParams)?.type == LayoutParams.TYPE_APPLICATION }
}

private class Foot(val activity: Any?, val isOverOthers: Boolean, val height: () -> Int)

/** What messages stand on, on the pages there are. */
private val feet = mutableStateListOf<Foot>()

private inline fun footOf(activity: Any?, isCounted: (Foot) -> Boolean): Int =
    feet.filter { it.activity === activity && isCounted(it) }.maxOfOrNull { it.height() } ?: 0

/** How high over the foot of [activity]'s page a message that stays is, which has to go [messagesOverThis] itself. */
internal fun footUnderOthers(activity: Activity?): Int = footOf(activity) { !it.isOverOthers }

/** While this is on a page its messages are [height] px over its foot at least; [isOverOthers]: [footUnderOthers]. */
@Composable
internal fun MessagesOver(isOverOthers: Boolean = false, height: () -> Int) {
    val activity = LocalActivity.current
    val latest by rememberUpdatedState(height)
    // Not a tab out of sight
    TabSeenEffect(activity) {
        val foot = Foot(activity, isOverOthers) { latest() }
        feet += foot
        onDispose { feet -= foot }
    }
}

/** Goes on what lies over a page's foot while it [isThere]: messages are over it, also on its way in. */
@Composable
internal fun messagesOverThis(isThere: Boolean = true, isOverOthers: Boolean = false): Modifier {
    val height = remember { mutableIntStateOf(0) }
    MessagesOver(isOverOthers) { if (isThere) height.intValue else 0 }
    return Modifier.onGloballyPositioned {
        height.intValue = it.findRootCoordinates().size.height - it.positionInRoot().y.toInt()
    }
}
