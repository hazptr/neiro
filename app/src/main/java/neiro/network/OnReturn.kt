package neiro.network

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.tachiyomi.util.system.isOnline

/**
 * Goes where something says that there was no connection, and only as long as it does: [again] is called once there is one
 * that can be used, or when it is next seen, if it isn't then.
 */
@Composable
fun OnReturn(again: suspend () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by rememberUpdatedState(again)
    LaunchedEffect(context, lifecycle) { lifecycle.onReturn(context::awaitUsable, context::isOnline) { now() } }
}

internal suspend fun Lifecycle.onReturn(
    awaitUsable: suspend () -> Unit,
    isOnline: () -> Boolean,
    again: suspend () -> Unit,
) = repeatOnLifecycle(Lifecycle.State.RESUMED) {
    // It may be gone again by the time it could be used
    do {
        awaitUsable()
    } while (!isOnline())
    again()
}
