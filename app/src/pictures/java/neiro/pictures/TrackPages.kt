package neiro.pictures

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import mihon.app.di.appGraph
import neiro.track.MANGABAKA
import neiro.track.NotTracked
import neiro.track.OnTracker
import neiro.track.ScanResults
import neiro.track.ScanState
import neiro.track.ScannedSeries
import neiro.track.TrackLists
import neiro.track.TrackNow
import neiro.track.TrackPage
import neiro.track.TrackPageState
import neiro.track.TrackTab
import tachiyomi.domain.manga.model.asMangaCover
import kotlin.time.Duration.Companion.days

// The page about a scan of the library, made as the app makes it

private const val MAL = 1L
private const val ANILIST = 2L
private const val KITSU = 3L

private fun series(at: Int) = Shelf.series(at).let { ScannedSeries(it.id, it.title, it.asMangaCover()) }

private fun tracked(at: Int, daysAgo: Int = 0, how: OnTracker = OnTracker.TRACKED, isTracking: Boolean = false) =
    ScanResults.Tracked(
        series = series(at),
        trackers = mapOf(
            ANILIST to OnTracker.TRACKED,
            MAL to if (isTracking) OnTracker.READY else OnTracker.TRACKED,
            KITSU to how,
        ),
        at = Shelf.now - daysAgo.days,
        isTracking = isTracking,
    )

private val someTracked = listOf(
    tracked(1, how = OnTracker.READY, isTracking = true),
    tracked(3, how = OnTracker.MISSING),
    tracked(11),
    tracked(4, how = OnTracker.LOGGED_OUT),
    tracked(10, daysAgo = 1),
    tracked(8, daysAgo = 1),
) + (13..22).map { tracked(it, daysAgo = 1) }

private val missed = listOf(
    ScanResults.Missed(series(0), NotTracked.SEVERAL_MATCHES),
    ScanResults.Missed(series(3), NotTracked.NO_MATCH),
    ScanResults.Missed(series(2), NotTracked.TRACKER_UNREACHED, MAL),
    ScanResults.Missed(series(10), NotTracked.LOGGED_OUT, KITSU),
    ScanResults.Missed(series(5), NotTracked.REMOVED),
    ScanResults.Missed(series(6), NotTracked.REFUSED, ANILIST, "This entry is locked for now, as somebody edits it."),
    ScanResults.Missed(series(7), NotTracked.MANGABAKA_UNREACHED),
)

private val ready = listOf(ScanResults.Ready(series(9), listOf(ANILIST, MAL)))

internal val trackPages: Array<Pair<String, Screen>> = arrayOf(
    "track-running" to { Page(ScanState.Running(31, 89), someTracked, missed) },
    "track-waits" to { Page(ScanState.Running(31, 89, ScanState.Wait.Site(MANGABAKA)), emptyList(), emptyList()) },
    "track-tracked" to { Page(ScanState.Over(16, 1, 0), someTracked.drop(1), missed) },
    "track-missed" to { Page(ScanState.Over(0, 1, 0), emptyList(), missed, ready, atWork = setOf(series(7).id)) },
    "track-missed-without-mangabaka" to {
        val none = listOf(0, 3, 10, 6, 7).map { ScanResults.Missed(series(it), NotTracked.NO_LINKS) }
        Page(ScanState.Over(4, 0, 0), emptyList(), none, isWithoutMangaBaka = true)
    },
    "track-nothing-new" to { Page(ScanState.Over(0, 0, 0), emptyList(), missed.take(2)) },
    "track-none" to { Page(ScanState.None, emptyList(), emptyList()) },
)

@Composable
private fun Page(
    scan: ScanState,
    tracked: List<ScanResults.Tracked>,
    missed: List<ScanResults.Missed>,
    ready: List<ScanResults.Ready> = emptyList(),
    atWork: Set<Long> = emptySet(),
    isWithoutMangaBaka: Boolean = false,
) {
    val trackers = LocalContext.current.appGraph.trackerManager
    val state = remember {
        val lists = TrackLists(listOf(ANILIST, MAL, KITSU), TimeZone.UTC) { trackers.get(it)!!.name }
        val now = TrackNow(
            scan = scan,
            results = ScanResults(tracked, ready, emptyList(), missed),
            today = Shelf.now.toLocalDateTime(TimeZone.UTC).date,
            atWork = atWork,
            isWorking = true,
        )
        val all = listOf(lists.tracked(now, emptyList()), lists.notTracked(now, emptyList()))
        val fills = scan is ScanState.Running
        TrackPageState(scan, all.filter { it.count > 0 || (fills && it.tab == TrackTab.TRACKED) }, isWithoutMangaBaka)
    }
    TrackPage(
        state = state,
        tracker = trackers::get,
        onOpen = {},
        onAct = { _, _ -> },
        onStart = {},
        onCancel = {},
        onMangaBaka = {},
        onHold = {},
        navigateUp = {},
        snackbars = remember { SnackbarHostState() },
    )
}
