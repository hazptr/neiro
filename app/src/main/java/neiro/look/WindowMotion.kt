package neiro.look

import android.app.Activity
import android.os.Build
import android.view.View
import androidx.annotation.AnimRes
import eu.kanade.tachiyomi.R

/**
 * The reader and the WebView screen come and go as pages do ([PageMotion]). Android moves their windows, by files that
 * are picked here: it wouldn't pick one for right to left by the app's own language.
 */
object WindowMotion {

    /** First in `onCreate`. */
    fun open(activity: Activity) = move(activity, opens = true)

    /** Last in `finish`. */
    fun close(activity: Activity) = move(activity, opens = false)

    private fun move(activity: Activity, opens: Boolean) {
        val isRtl = activity.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val files = WindowFiles.of(LookPreferences.instance.look.get().motion.pages, opens, isRtl)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                if (opens) Activity.OVERRIDE_TRANSITION_OPEN else Activity.OVERRIDE_TRANSITION_CLOSE,
                files.comes,
                files.goes,
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(files.comes, files.goes)
        }
    }
}

/** What moves the window that [comes] and the one that [goes]. */
internal data class WindowFiles(@AnimRes val comes: Int, @AnimRes val goes: Int) {
    companion object {
        fun of(move: PageMove, opens: Boolean, isRtl: Boolean): WindowFiles = when (move) {
            PageMove.BESIDE -> when {
                opens && isRtl -> WindowFiles(R.anim.neiro_beside_open_in_rtl, R.anim.neiro_beside_open_out_rtl)
                opens -> WindowFiles(R.anim.neiro_beside_open_in, R.anim.neiro_beside_open_out)
                isRtl -> WindowFiles(R.anim.neiro_beside_close_in_rtl, R.anim.neiro_beside_close_out_rtl)
                else -> WindowFiles(R.anim.neiro_beside_close_in, R.anim.neiro_beside_close_out)
            }

            PageMove.OVER -> when {
                opens && isRtl -> WindowFiles(R.anim.neiro_over_open_in_rtl, R.anim.neiro_over_open_out)
                opens -> WindowFiles(R.anim.neiro_over_open_in, R.anim.neiro_over_open_out)
                isRtl -> WindowFiles(R.anim.neiro_over_close_in, R.anim.neiro_over_close_out_rtl)
                else -> WindowFiles(R.anim.neiro_over_close_in, R.anim.neiro_over_close_out)
            }
        }
    }
}
