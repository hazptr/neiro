package neiro.track

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.presentation.more.settings.screen.openSettings
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.presentation.core.util.isTabletUi
import neiro.settings.NeiroSettingsScreen
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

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

/** Whether the user is logged in to a tracker that series have to be put on. */
@Composable
fun hasTracker(trackers: TrackerManager): Boolean {
    val loggedIn by remember { trackers.loggedInTrackersFlow() }.collectAsState(trackers.loggedInTrackers())
    return loggedIn.any { it !is EnhancedTracker }
}

/** The two answers about tracking, for each tracker one the library is tracked on. */
@Composable
fun TrackingAnswerRows(trackers: TrackerManager) = Column {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val loggedIn by remember { trackers.loggedInTrackersFlow() }.collectAsState(trackers.loggedInTrackers())
    val trackedOn by graph.trackingAnswers.trackedOn.collectAsState(emptySet())
    val matches by graph.trackingAnswers.matches.collectAsState(null)
    loggedIn.filter { TrackFinder.trackerOf(it.id) != null }.forEach { tracker ->
        SwitchPreferenceWidget(
            title = stringResource(MR.strings.neiro_track_library),
            subtitle = tracker.name,
            checked = tracker.id in trackedOn,
            onCheckedChanged = { graph.autoTracking.trackLibrary(listOf(tracker.id), it) },
        )
    }
    SwitchPreferenceWidget(
        title = stringResource(MR.strings.neiro_match_mangabaka),
        checked = matches == true,
        onCheckedChanged = graph.autoTracking::matchWithMangaBaka,
    )
}
