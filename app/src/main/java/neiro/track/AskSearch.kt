package neiro.track

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.more.settings.screen.SettingsTrackingScreen
import eu.kanade.presentation.more.settings.screen.openSettings
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.ui.manga.track.TrackerSearchViewModel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.presentation.core.util.isTabletUi
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/** The search of the tracker [offer] is looking on, in a sheet; a tap on what it finds picks that. */
@Composable
internal fun AskSearch(offer: AskOffer, ask: AskTracking) {
    val trackerId = offer.searching ?: return
    val scope = rememberCoroutineScope()
    val onDismissRequest = { offer.searching = null }
    val model = assistedMetroViewModel<TrackerSearchViewModel, TrackerSearchViewModel.Factory>(
        key = "neiro-ask-${offer.manga.id}-$trackerId",
    ) {
        create(mangaId = offer.manga.id, currentUrl = null, initialQuery = offer.manga.title, trackerId = trackerId)
    }
    val state by model.state.collectAsState()
    val query = rememberTextFieldState(offer.manga.title)
    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        TrackerSearch(
            state = query,
            onDispatchQuery = { model.trackingSearch(query.text.toString()) },
            queryResult = state.queryResult,
            selected = null,
            onSelectedChange = { scope.launch { offer.pick(ask, it) } },
            onConfirmSelection = {},
            onDismissRequest = onDismissRequest,
            supportsPrivateTracking = false,
            tracker = model.tracker,
        )
    }
}

/**
 * Says in [snackbars] what was set in a tray's menu and, on the page of the series [mangaId], what of it couldn't be
 * linked; [onTracking] opens its trackers.
 */
@Composable
fun TrackMessages(snackbars: SnackbarHostState, mangaId: Long? = null, onTracking: () -> Unit = {}) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val isTabletUi = isTabletUi()
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val openTracking by rememberUpdatedState(onTracking)
    LaunchedEffect(graph, snackbars, mangaId, lifecycle) {
        suspend fun say(message: String, action: String, onAction: () -> Unit) {
            snackbars.currentSnackbarData?.dismiss()
            if (snackbars.showSnackbar(message, action) == SnackbarResult.ActionPerformed) onAction()
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                graph.askTracking.chosen.collect { start ->
                    val message = with(context) {
                        "${stringResource(MR.strings.neiro_start_tracking)}: ${stringResource(start.title)}"
                    }
                    say(message, context.stringResource(MR.strings.label_settings)) {
                        navigator.openSettings(SettingsTrackingScreen, isTabletUi)
                    }
                }
            }
            if (mangaId == null) return@repeatOnLifecycle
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

/** Whether the user is logged in to a tracker that series have to be put on. */
@Composable
fun hasTracker(trackers: TrackerManager): Boolean {
    val loggedIn by remember { trackers.loggedInTrackersFlow() }.collectAsState(trackers.loggedInTrackers())
    return loggedIn.any { it !is EnhancedTracker }
}
