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
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/** What there is to say of a pick that failed. */
internal sealed class Failure(val message: StringResource) {
    data object NotTracked : Failure(MR.strings.neiro_tracking_failed)
    data object LoggedOut : Failure(MR.strings.login_title)

    /** The tracker's own [words]. */
    data class Said(val words: String) : Failure(MR.strings.neiro_tracking_failed)
}

/** Why those of [picks] failed that did, each with the trackers it is said of, by their ids. */
internal fun failuresOf(picks: List<AutoTracking.Pick>): Map<Failure, List<Long>> = picks.filter { it.hasFailed }
    .groupBy({ pick ->
        if (pick.needsLogin) Failure.LoggedOut else pick.said?.let(Failure::Said) ?: Failure.NotTracked
    }) {
        it.trackerId
    }

/**
 * Says in [snackbars] what of the series [mangaId] couldn't be linked; [onTracking] opens its trackers. Also that a change
 * of the user's failed as a site has a check for him, and opens that.
 */
@Composable
fun TrackMessages(snackbars: SnackbarHostState, mangaId: Long, onTracking: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val trackers = remember { context.appGraph.trackerManager }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val openTracking by rememberUpdatedState(onTracking)
    LaunchedEffect(graph, snackbars, mangaId, lifecycle) {
        suspend fun say(message: String, action: String, onAction: () -> Unit) {
            snackbars.currentSnackbarData?.dismiss()
            if (snackbars.showSnackbar(message, action) == SnackbarResult.ActionPerformed) onAction()
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                val tracker = trackers.animePlanet
                tracker.tellsOfCheck.collect {
                    val message = "${tracker.name}: ${context.stringResource(MR.strings.neiro_tracking_check)}"
                    // Not said any more once he passed it another way
                    val passed = launch {
                        val _ = tracker.needsCheckFlow.first { !it }
                        snackbars.currentSnackbarData?.dismiss()
                    }
                    say(message, context.stringResource(MR.strings.neiro_explorer_open)) {
                        val _ = openCheck(context, tracker)
                    }
                    passed.cancel()
                }
            }
            graph.autoTracking.picks(mangaId).collect { picks ->
                val lines = failuresOf(picks).map { (what, ids) ->
                    val names = ids.joinToString { trackers.get(it)?.name.orEmpty() }
                    if (what is Failure.Said) "$names: ${what.words}" else context.stringResource(what.message, names)
                }
                if (lines.isEmpty()) return@collect
                graph.autoTracking.forgetFailed(mangaId)
                launch {
                    say(
                        lines.joinToString("\n"),
                        context.stringResource(MR.strings.manga_tracking_tab),
                    ) { openTracking() }
                }
            }
        }
    }
}
