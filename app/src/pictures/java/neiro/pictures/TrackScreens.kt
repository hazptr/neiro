package neiro.pictures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import neiro.story.StoryTrack
import neiro.story.storyOf
import neiro.track.Adding
import neiro.track.AutoTrackingGraph
import neiro.track.ListStatus
import neiro.track.Lookup
import neiro.track.Match
import neiro.track.MatchContent
import neiro.track.MatchList
import neiro.track.PageTracking
import neiro.track.TrackPopup
import neiro.track.TrackState
import org.robolectric.RuntimeEnvironment
import tachiyomi.domain.manga.model.MangaTracker

// Tracking on the page of a series, in every state it can be in

/** Logged in to the trackers with [ids], as long as this is shown. */
@Composable
internal fun LoggedIn(ids: List<Long>, content: Screen) {
    val trackers = RuntimeEnvironment.getApplication().appGraph.trackerManager
    remember { ids.forEach { trackers.get(it)!!.saveCredentials("reader", "secret") } }
    DisposableEffect(Unit) { onDispose { ids.forEach { trackers.get(it)!!.saveCredentials("", "") } } }
    content()
}

/** Does [act] once the screen is there, with the time for a tray to open after it. */
@Composable
internal fun Later(act: suspend () -> Unit) {
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        repeat(12) {
            if (it == 3) act()
            withFrameNanos {}
            frame = it
        }
    }
    // A picture is taken once two frames are the same, which these aren't until then
    Box(Modifier.size(1.dp).background(Color(frame % 11 * 20, 0, 0, if (frame < 11) 255 else 0)))
}

private fun match(title: String, type: String, year: Int?, cover: String) =
    Match(title, type, year, cover, mapOf(MangaTracker.AniList to "2"))

internal val oneFound =
    Lookup.One(match(Shelf.reading.title, "manhwa", 2023, "https://neiro.invalid/cover/0"), listOf(2))

/** A long name and no cover. */
internal val longFound = match(Shelf.long.title, "manga", 1870, "")

internal val allFound = listOf(0, 3, 4, 5, 6, 7, 11).map { at ->
    val series = Shelf.series(at)
    val type = if (at == 4) "Light novel" else "manga"
    match(series.title, type, (1990 + at).takeIf { at != 11 }, series.thumbnailUrl.orEmpty())
} + longFound

internal fun tracked(
    vararg on: Long,
    points: Int? = null,
    status: ListStatus = ListStatus.READING,
    adding: Adding? = null,
    canUndo: Boolean = false,
): TrackState.Tracked {
    val tracks = on.map { StoryTrack(it, MangaTracker.AniList, status.label, place = 14.0, score = null) }
    return TrackState.Tracked(tracks, tracks.first(), status, points, adding, canUndo)
}

/** On none of the lists of [on] yet; or on that of its first, where [isListed]. */
internal fun waiting(vararg on: Long, isWorking: Boolean = false, isListed: Boolean = false): TrackState.Tracked {
    val tracks = on.map { StoryTrack(it, MangaTracker.AniList, status = null, place = null, score = null) }
    if (!isListed) {
        return TrackState.Tracked(
            on = tracks,
            furthest = tracks.first(),
            status = null,
            points = null,
            canUndo = true,
            isWaiting = true,
            isWorking = isWorking,
        )
    }
    val first = tracks.first().copy(status = ListStatus.READING.label, place = 14.0)
    return TrackState.Tracked(listOf(first) + tracks.drop(1), first, ListStatus.READING, points = null, canUndo = true)
}

/** The series' page with its tracking in [state], and [popup] open, which [came by itself][isUnasked] or not. */
@Composable
internal fun Tracks(state: TrackState, popup: TrackPopup? = null, isUnasked: Boolean = false) = LoggedIn(listOf(1, 2)) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = storyOf(Shelf.reading.id)
    val page = remember {
        val tracking = context.metroGraph<AutoTrackingGraph>().seriesTrackings.of(Shelf.reading.id, scope)
        PageTracking(tracking, context.appGraph.trackerManager, scope, MutableStateFlow(state)).also { page ->
            popup?.let { page.open(it, isUnasked) }
        }
    }
    LaunchedEffect(model.isKnown) { model.tracking = page }
    Reading()
}

/** The list a series is picked from, with what was found by MangaBaka or [on] a tracker. */
@Composable
internal fun Matches(results: MatchList.Results, on: Long? = null) {
    val trackers = LocalContext.current.appGraph.trackerManager
    MatchContent(
        state = MatchList.State(Shelf.reading.title, on, firstTracker = 2, results),
        manga = Shelf.reading,
        tracker = trackers::get,
        onSearch = {},
        onSearchOn = {},
        onRetry = {},
        trackersOf = { emptyList() },
        onPick = { _, _ -> },
        onNone = {},
    )
}

/** The popup that comes by itself for a series whose ids lead to [on], over [state]. */
@Composable
internal fun Asked(
    on: List<Long>,
    looking: List<Long> = emptyList(),
    state: (TrackPopup.Named) -> TrackState = { TrackState.Untracked(on, named = on, asks = it) },
) = TrackPopup.Named(on, looking).let { Tracks(state(it), it, isUnasked = true) }

/** The one that comes by itself for the [match] with its name. */
@Composable
internal fun Same(match: Match, on: List<Long>) =
    Tracks(TrackState.Untracked(lookup = oneFound), TrackPopup.Same(match, on), isUnasked = true)
