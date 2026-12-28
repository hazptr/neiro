package neiro.track

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/** The search that is open over the tray of [offer]. */
@Composable
internal fun AskSearch(offer: AskOffer, onTracked: () -> Unit) {
    val start = offer.search ?: return
    EntrySearchSheet(offer.manga.id, start, onTracked, onDismissRequest = offer::endSearch)
}

/**
 * Says in [snackbars] what of the series [mangaId] couldn't be linked; [onTracking] opens its trackers.
 */
@Composable
fun TrackMessages(snackbars: SnackbarHostState, mangaId: Long, onTracking: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val openTracking by rememberUpdatedState(onTracking)
    LaunchedEffect(graph, snackbars, mangaId, lifecycle) {
        suspend fun say(message: String, action: String, onAction: () -> Unit) {
            snackbars.currentSnackbarData?.dismiss()
            if (snackbars.showSnackbar(message, action) == SnackbarResult.ActionPerformed) onAction()
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            graph.autoTracking.picks(mangaId).collect { picks ->
                val names = picks.filter { it.hasFailed }.map { graph.askTracking.nameOf(it.trackerId) }
                if (names.isEmpty()) return@collect
                graph.autoTracking.forgetFailed(mangaId)
                launch {
                    say(
                        context.stringResource(MR.strings.neiro_tracking_failed, names.joinToString()),
                        context.stringResource(MR.strings.manga_tracking_tab),
                    ) { openTracking() }
                }
            }
        }
    }
}
