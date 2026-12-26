package neiro.look

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import eu.kanade.tachiyomi.util.system.animatorDurationScale

/** The screen as it was in the look before, while it goes. */
private var leaving by mutableStateOf<ImageBitmap?>(null)

/** Changes to a look, or to the next one: the screen as it was slides off over the new one ([LookChangeHost]). */
@Composable
internal fun rememberLookChange(): (Look?) -> Unit {
    val window = LocalActivity.current?.window
    return remember(window) {
        change@{ picked ->
            val preferences = LookPreferences.instance
            val look = picked ?: preferences.look.get().next
            if (look == preferences.look.get()) return@change
            val view = window?.decorView?.takeIf { it.width > 0 && it.height > 0 }
            if (view == null || view.context.animatorDurationScale == 0f) {
                preferences.pick(look)
                return@change
            }
            val still = createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val copied = { result: Int ->
                if (result == PixelCopy.SUCCESS) leaving = still.asImageBitmap()
                preferences.pick(look)
            }
            try {
                PixelCopy.request(window, still, copied, Handler(Looper.getMainLooper()))
            } catch (_: IllegalArgumentException) {
                // The window has nothing on screen to copy
                preferences.pick(look)
            }
        }
    }
}

/** Over the whole window, by MainActivity's host. */
@Composable
internal fun LookChangeHost() {
    val still = leaving ?: return
    val gone = remember(still) { Animatable(0f) }
    LaunchedEffect(still) {
        gone.animateTo(1f, tween(durationMillis = 280, easing = FastOutSlowInEasing))
        if (leaving == still) leaving = null
    }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1 else 1
    Image(
        bitmap = still,
        contentDescription = null,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { translationX = direction * gone.value * size.width }
            .then(appLook.pictureEdge(PictureEdge.END, 0f, Color.Unspecified))
            .clearAndSetSemantics {},
        contentScale = ContentScale.FillBounds,
    )
}
