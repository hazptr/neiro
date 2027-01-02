package neiro.pictures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.PreferenceScaffold
import kotlinx.coroutines.flow.MutableStateFlow
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import neiro.place.ReadOnList
import neiro.story.StoryTrack
import neiro.story.storyOf
import neiro.track.Adding
import neiro.track.AutoTrackingGraph
import neiro.track.Choice
import neiro.track.Choices
import neiro.track.ListStatus
import neiro.track.Lookup
import neiro.track.Match
import neiro.track.MatchContent
import neiro.track.MatchList
import neiro.track.PageTracking
import neiro.track.ProgressSent
import neiro.track.ScanState
import neiro.track.TrackPopup
import neiro.track.TrackState
import neiro.track.TrackingSettingsActions
import neiro.track.TrackingSettingsState
import neiro.track.trackersWithLogin
import neiro.track.trackingRows
import org.robolectric.RuntimeEnvironment
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.AlertDialogContent
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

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

/** The series' page with a [tracker] that has it read from chapter 15 to [to]. */
@Composable
internal fun OnList(tracker: String, to: Double) {
    val model = storyOf(Shelf.reading.id)
    // What the page finds itself is none. That may come right after this, so it's said with every composition, which
    // an effect with the same key isn't
    val found = model.onList
    SideEffect {
        if (found == null) model.onList = ReadOnList(tracker, to, from = Shelf.READ + 1.0, emptyList())
    }
    Tracks(tracked(3, status = ListStatus.READING))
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

/** The one that comes by itself for the [match] with its name. */
@Composable
internal fun Same(match: Match, on: List<Long>) =
    Tracks(TrackState.Untracked(lookup = oneFound), TrackPopup.Same(match, on), isUnasked = true)

private val doing = TrackingSettingsState(
    own = emptyList(),
    toDo = null,
    isAsking = false,
    addsOn = emptySet(),
    asks = true,
    progress = ProgressSent.ALWAYS,
    isMatched = true,
)

private val kitsu = TrackingSettingsState.Own(3, "Kitsu", "lantern45", isLost = false, needsCheck = false)
private val aniList = TrackingSettingsState.Own(2, "AniList", "lantern", isLost = false, needsCheck = false)
private val animePlanet = TrackingSettingsState.Own(1001, "Anime-Planet", "lantern", isLost = false, needsCheck = true)

/** One tracker, and something to check. */
internal val oneTracker =
    doing.copy(own = listOf(kitsu), toDo = TrackingSettingsState.ToDo.ToCheck(13), addsOn = setOf(3))

/** One of them logged out, and one with a check. */
internal val manyTrackers = doing.copy(
    own = listOf(kitsu.copy(isLost = true), aniList, animePlanet),
    toDo = TrackingSettingsState.ToDo.Running(ScanState.Running(17, 31)),
    addsOn = setOf(2, 3),
    asks = false,
    progress = ProgressSent.ONLY_ASK,
    isMatched = false,
)
internal val trackingOff = doing.copy(own = listOf(aniList, kitsu), toDo = TrackingSettingsState.ToDo.NotOn(31))
internal val noTracker = doing

/** The page of the trackers in [state]. */
@Composable
internal fun TrackingPage(state: TrackingSettingsState) = PreferenceScaffold(
    titleRes = MR.strings.pref_category_tracking,
    onBackPressed = {},
    itemsProvider = {
        trackingRows(state, trackersWithLogin(), TrackingSettingsActions({}, {}, {}, {}, {}, {}, {}))
    },
)

/** The dialog of one of its rows, over the page. Android's own, a window by itself, isn't in a picture. */
@Composable
internal fun <T> TrackingDialog(title: StringResource, choices: List<Choice<T>>, now: T) {
    TrackingPage(oneTracker)
    Box(Modifier.fillMaxSize().background(DrawerDefaults.scrimColor), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.widthIn(max = 324.dp),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
        ) {
            AlertDialogContent(
                title = { Text(stringResource(title)) },
                text = { Choices(choices, now) {} },
                buttons = { TextButton(onClick = {}) { Text(stringResource(MR.strings.action_cancel)) } },
            )
        }
    }
}
