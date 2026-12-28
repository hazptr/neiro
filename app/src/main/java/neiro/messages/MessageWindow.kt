package neiro.messages

import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.util.view.setComposeContent
import neiro.ui.ComesAndGoes
import neiro.ui.Toast
import neiro.ui.toastPlace
import tachiyomi.core.common.util.system.logcat

/**
 * A window for messages at the foot of [activity], over its sheets and dialogs. As Android's toasts it lets touches
 * through and takes no focus. [onGone] is called when a message has gone and none has come.
 */
internal class MessageWindow(val activity: BaseActivity, private val onGone: (MessageWindow) -> Unit) {
    private val decor = activity.window.decorView
    private var text by mutableStateOf<String?>(null)
    private var view: View? = null

    // Up from the foot, over whatever comes; never down again under someone's eyes
    private val follows = ViewTreeObserver.OnPreDrawListener {
        val view = view
        val foot = foot()
        val place = view?.layoutParams as? LayoutParams
        if (place != null && view.isAttachedToWindow && foot > place.y) {
            place.y = foot
            activity.windowManager.updateViewLayout(view, place)
        }
        true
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
                ComesAndGoes(text, Modifier.fillMaxWidth(), Alignment.BottomCenter, { onGone(this@MessageWindow) }) {
                    Toast(AnnotatedString(it), Modifier.toastPlace(), action = null, onAction = {}, onClose = null)
                }
            }
        }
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
        return true
    }

    private fun remove() {
        val old = view as? ComposeView ?: return
        view = null
        decor.viewTreeObserver.removeOnPreDrawListener(follows)
        decor.viewTreeObserver.removeOnWindowFocusChangeListener(staysOnTop)
        activity.windowManager.removeViewImmediate(old)
        old.disposeComposition()
    }

    private fun params() = LayoutParams(
        LayoutParams.MATCH_PARENT,
        LayoutParams.WRAP_CONTENT,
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
        y = foot()
        softInputMode = LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
    }

    /** What it stands on: the keyboard, the page's bar or Android's, also while that is hidden. */
    private fun foot(): Int {
        val insets = ViewCompat.getRootWindowInsets(decor)
        val bars = insets?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        val keyboard = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        val under = feet.filter { it.activity === activity }.maxOfOrNull { it.height() } ?: 0
        return maxOf(bars, keyboard, under)
    }

    /** Whether a dialog or a sheet has opened since. */
    private fun isCovered(): Boolean = WindowInspector.getGlobalWindowViews()
        .takeLastWhile { it !== view }
        .any { (it.layoutParams as? LayoutParams)?.type == LayoutParams.TYPE_APPLICATION }
}

private class Foot(val activity: Any?, val height: () -> Int)

/** What messages stand on, on the pages there are. */
private val feet = mutableListOf<Foot>()

/** While this is on a page its messages are [height] px over its foot at least. */
@Composable
internal fun MessagesOver(height: () -> Int) {
    val activity = LocalActivity.current
    val latest by rememberUpdatedState(height)
    DisposableEffect(activity) {
        val foot = Foot(activity) { latest() }
        feet += foot
        onDispose { feet -= foot }
    }
}

/** Goes on a bar at the foot of a page: messages are over it. */
@Composable
internal fun messagesOverBar(): Modifier {
    val height = remember { mutableIntStateOf(0) }
    MessagesOver { height.intValue }
    return Modifier.onSizeChanged { height.intValue = it.height }
}

/** Goes on what floats over a page while it [isThere]: messages are over it. */
@Composable
internal fun messagesOverThis(isThere: Boolean): Modifier {
    val height = remember { mutableIntStateOf(0) }
    MessagesOver { if (isThere) height.intValue else 0 }
    return Modifier.onPlaced {
        height.intValue = it.findRootCoordinates().size.height - it.positionInRoot().y.toInt()
    }
}
