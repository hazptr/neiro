package neiro.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job

/**
 * A scope that ends with its [viewer]. Not by a `key` round `rememberCoroutineScope`: as that changes beside the page,
 * Compose counts the page as all that has just come into it, and crashes on what is then shown after the page.
 */
@Composable
internal fun rememberViewerScope(viewer: Viewer?): CoroutineScope {
    val context = rememberCoroutineScope().coroutineContext
    val scope = remember(viewer) { CoroutineScope(context + Job(context.job)) }
    DisposableEffect(scope) { onDispose { scope.cancel() } }
    return scope
}
