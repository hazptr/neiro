package neiro.app

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.AnimatedVectorDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import eu.kanade.tachiyomi.R

private const val TAPS = 5
private const val TAP_GAP = 1000L
private const val ICON_SCALE = 1.45F

/** Tapping the logo [TAPS] times in a row writes the brush icon again, full screen. Tap to replay. */
val splashEgg: Modifier = SplashEggElement

private data object SplashEggElement : ModifierNodeElement<SplashEggNode>() {
    override fun create() = SplashEggNode()
    override fun update(node: SplashEggNode) = Unit
}

private class SplashEggNode : DelegatingNode(), CompositionLocalConsumerModifierNode {
    private var taps = 0
    private var lastTap = 0L
    private var dialog: Dialog? = null

    init {
        delegate(SuspendingPointerInputModifierNode { detectTapGestures(onTap = { onTap() }) })
    }

    private fun onTap() {
        val now = SystemClock.uptimeMillis()
        taps = if (now - lastTap <= TAP_GAP) taps + 1 else 1
        lastTap = now
        if (taps < TAPS) return
        taps = 0
        currentValueOf(LocalView).performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        show()
    }

    // the screen holding the logo is going away: close the egg with it rather than leak its window
    override fun onDetach() {
        dialog?.dismiss()
        dialog = null
    }

    private fun show() {
        val context = currentValueOf(LocalContext)
        val brush = context.getDrawable(R.drawable.neiro_splash) as AnimatedVectorDrawable
        val icon = ImageView(context).apply { setImageDrawable(brush) }
        val root = FrameLayout(context).apply {
            setBackgroundColor(context.getColor(R.color.neiro_splash_background))
            // the drawable is the splash canvas, about twice the icon: this makes the icon about 70% of the short side
            val metrics = context.resources.displayMetrics
            val size = (minOf(metrics.widthPixels, metrics.heightPixels) * ICON_SCALE).toInt()
            addView(icon, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            setOnClickListener {
                if (brush.isRunning) return@setOnClickListener
                brush.reset()
                brush.start()
            }
        }
        dialog = Dialog(context, android.R.style.Theme_Material_NoActionBar).apply {
            setContentView(root)
            window?.let { window ->
                WindowCompat.setDecorFitsSystemWindows(window, false)
                @Suppress("DEPRECATION")
                window.statusBarColor = Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = context.getColor(R.color.neiro_splash_navigation_bar)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                WindowCompat.getInsetsController(window, root).apply {
                    isAppearanceLightStatusBars = context.resources.getBoolean(R.bool.lightStatusBar)
                    isAppearanceLightNavigationBars = context.resources.getBoolean(R.bool.lightNavigationBar)
                }
            }
            setOnShowListener { brush.start() }
            setOnDismissListener { dialog = null }
            show()
        }
    }
}
