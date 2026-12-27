package neiro.ui

import android.os.Build
import android.view.View
import android.view.WindowInsets.Type
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/**
 * Back closes the keyboard before it does anything else in this window. The system's own handler for that stands behind
 * any of the app's that comes on while the keyboard is up, as those of a search do with its first letter. Before Android
 * 13 back goes to the keyboard first anyway.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackHidesKeyboard() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !WindowInsets.isImeVisible) return
    val view = LocalView.current
    DisposableEffect(view) {
        val stop = view.onBackHideKeyboard()
        onDispose(stop)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun View.onBackHideKeyboard(): () -> Unit {
    val dispatcher = findOnBackInvokedDispatcher() ?: return {}
    val callback = OnBackInvokedCallback { windowInsetsController?.hide(Type.ime()) }
    dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
    return { dispatcher.unregisterOnBackInvokedCallback(callback) }
}
