package neiro.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Scrolls [state] back to its first item when a tap lands on the modified element outside its buttons. */
fun scrollToTopOnTap(state: LazyListState): Modifier = Modifier.pointerInput(state) {
    coroutineScope {
        // Buttons consume their own taps, so only taps on the bar itself get here
        detectTapGestures(onTap = { launch { state.animateScrollToItem(0) } })
    }
}
