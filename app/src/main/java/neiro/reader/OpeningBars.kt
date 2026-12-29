package neiro.reader

import android.animation.ValueAnimator
import android.os.Build
import android.view.MotionEvent
import androidx.core.animation.doOnEnd
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationControlListenerCompat
import androidx.core.view.WindowInsetsAnimationControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import neiro.look.LookMotion
import kotlin.time.Duration.Companion.seconds

/** The system bars over a reader that opens: they stay until it has come in, and leave then. */
internal class OpeningBars(private val activity: ReaderActivity) : WindowInsetsAnimationControlListenerCompat {
    private val bars = WindowInsetsCompat.Type.systemBars()
    private val window = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    private var isOpening = true
    private var leaving: ValueAnimator? = null

    init {
        activity.lifecycleScope.launch {
            // Android may not say that it is in
            delay(1.seconds)
            arrived()
        }
    }

    /** Whether they needn't be hidden now, since they are about to leave, or on their way. */
    fun hides(): Boolean = isOpening || leaving != null

    /**
     * From `ReaderActivity.dispatchTouchEvent`: while the reader comes in, Android tells a touch from the window's own
     * corner, which is on its way; the page is meant where it will be.
     */
    fun place(touch: MotionEvent) {
        if (!isOpening) return
        val corner = IntArray(2).also(activity.window.decorView::getLocationOnScreen)
        touch.setLocation(touch.rawX - corner[0], touch.rawY - corner[1])
    }

    /** From `ReaderActivity.onEnterAnimationComplete`. */
    fun arrived() {
        if (!isOpening) return
        isOpening = false
        if (!isHidden()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !ValueAnimator.areAnimatorsEnabled()) {
            window.hide(bars)
        } else {
            window.controlWindowInsetsAnimation(bars, LookMotion.BARS_MS, null, null, this)
        }
    }

    private fun isHidden() =
        !activity.viewModel.state.value.menuVisible && activity.settingsViewModel.general.value.fullscreen

    override fun onReady(controller: WindowInsetsAnimationControllerCompat, types: Int) {
        val from = controller.currentInsets
        val to = controller.hiddenStateInsets
        leaving = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = LookMotion.BARS_MS
            addUpdateListener {
                if (!controller.isReady) return@addUpdateListener
                val part = it.animatedFraction
                fun between(a: Int, b: Int) = a + ((b - a) * part).toInt()
                val insets = Insets.of(
                    between(from.left, to.left),
                    between(from.top, to.top),
                    between(from.right, to.right),
                    between(from.bottom, to.bottom),
                )
                controller.setInsetsAndAlpha(insets, 1f, part)
            }
            doOnEnd { if (controller.isReady) controller.finish(false) }
            start()
        }
    }

    override fun onFinished(controller: WindowInsetsAnimationControllerCompat) {
        leaving = null
    }

    /**
     * Something else moves them now, or they can't be moved: the menu that opens, or another window on top. Android is
     * still taking this one away and refuses the next until it is done.
     */
    override fun onCancelled(controller: WindowInsetsAnimationControllerCompat?) {
        val last = leaving
        leaving = null
        last?.cancel()
        activity.window.decorView.post { if (isHidden()) window.hide(bars) }
    }
}
