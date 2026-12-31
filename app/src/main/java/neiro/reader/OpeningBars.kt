package neiro.reader

import android.view.MotionEvent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * The system bars over a reader that opens: they stay until it has come in, and leave then. Android takes them away, as
 * it does when the menu closes: with an animation of our own they stayed on Android 17.
 */
internal class OpeningBars(private val activity: ReaderActivity) {
    private var isOpening = true

    init {
        activity.lifecycleScope.launch {
            // Android may not say that it is in
            delay(1.seconds)
            arrived()
        }
    }

    /** Whether they needn't be hidden now, since they are about to leave. */
    fun hides(): Boolean = isOpening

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
        val isHidden =
            !activity.viewModel.state.value.menuVisible && activity.settingsViewModel.general.value.fullscreen
        if (!isHidden) return
        WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            .hide(WindowInsetsCompat.Type.systemBars())
    }
}
