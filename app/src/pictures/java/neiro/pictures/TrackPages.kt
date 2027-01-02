package neiro.pictures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import mihon.app.di.appGraph
import neiro.look.lookColors
import neiro.track.Doubt
import neiro.track.MANGABAKA
import neiro.track.Match
import neiro.track.NotTracked
import neiro.track.OnTracker
import neiro.track.Proof
import neiro.track.ReadTo
import neiro.track.ReadyChoices
import neiro.track.ScanResults
import neiro.track.ScanState
import neiro.track.ScannedSeries
import neiro.track.TrackLists
import neiro.track.TrackNow
import neiro.track.TrackPage
import neiro.track.TrackPageState
import neiro.track.TrackTo
import neiro.track.TrackView
import neiro.track.TrackersToPick
import neiro.trackers.MihonTracker
import tachiyomi.domain.manga.model.MangaTracker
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

/** One he took off before, one that can only go where he has it off, and one that is linked by its title alone. */
private val someReady = listOf(1, 3, 11, 4).map { ScanResults.Ready(series(it), listOf(ANILIST, MAL, KITSU)) } +
    ScanResults.Ready(series(10), listOf(ANILIST), isLeftOut = true) +
    ScanResults.Ready(series(8), listOf(KITSU)) +
    ScanResults.Ready(series(5), listOf(ANILIST, MAL), isUnsure = true) +
    (13..22).map { ScanResults.Ready(series(it), listOf(ANILIST, MAL)) }

private val read = (0..22).associate { at ->
    series(at).id to when (at) {
        3, 13 -> ReadTo.Nothing
        11 -> ReadTo.End
        else -> ReadTo.Chapter(if (at == 4) 10.5 else at * 23.0)
    }
}

private fun toCheck(at: Int, type: String = "manga", year: Int = 2009 + at, cover: Int = at, title: Int = at) =
    ScanResults.ToCheck(
        series = series(at),
        match = Match(
            title = Shelf.series(title).title,
            type = type,
            year = year,
            cover = "https://neiro.invalid/cover/$cover",
            ids = mapOf(MangaTracker.AniList to "$at", MangaTracker.MyAnimeList to "$at", MangaTracker.Kitsu to "$at"),
        ),
    )

private fun ScanResults.ToCheck.because(
    isByAuthor: Boolean = true,
    doubt: Doubt? = null,
    chapters: Match.Chapters? = null,
) = copy(
    match = match.copy(
        isByAuthor = isByAuthor,
        doubt = doubt,
        proof = if (isByAuthor && doubt == null) Proof.NAME_AND_AUTHOR else Proof.NAME,
        chapters = chapters,
    ),
)

/** One of each that differs in how sure it is, the rest by title and author. */
private val found = listOf(toCheck(9), toCheck(1, "manhwa"), toCheck(3, cover = 6, title = 6), toCheck(0), toCheck(2))
    .zip(
        listOf<ScanResults.ToCheck.() -> ScanResults.ToCheck>(
            { because() },
            { because(isByAuthor = false) },
            { because(isByAuthor = false, Doubt.AUTHOR) },
            { because(doubt = Doubt.CHAPTERS, chapters = Match.Chapters(here = 12, there = 180)) },
            { because(doubt = Doubt.COLOR) },
        ),
    ) { one, how -> one.how() } + (4..22).filter { it != 9 }.map { toCheck(it).because() }

internal val trackPages: Array<Pair<String, Screen>> = arrayOf(
    "track-running" to { Page(ScanState.Running(31, 89), someTracked, missed) },
    "track-waits" to { Page(ScanState.Running(31, 89, ScanState.Wait.Site(MANGABAKA)), emptyList(), emptyList()) },
    "track-tracked" to { Page(ScanState.Over(16, 1, 0), someTracked.drop(1), missed) },
    "track-missed" to { Page(ScanState.Over(0, 1, 0), emptyList(), missed, ready, atWork = setOf(series(7).id)) },
    "track-missed-without-mangabaka" to {
        val none = listOf(0, 3, 10, 6, 7).map { ScanResults.Missed(series(it), NotTracked.NO_LINKS) }
        Page(ScanState.Over(4, 0, 0), emptyList(), none, isWithoutMangaBaka = true)
    },
    "track-check" to
        { Page(ScanState.Over(0, 24, 0), emptyList(), missed, toCheck = found, unticked = series(3).id) },
    "track-check-running" to { Page(ScanState.Running(31, 89), emptyList(), missed, toCheck = found.take(2)) },
    "track-check-none" to {
        Page(ScanState.Over(0, 2, 0), emptyList(), missed, toCheck = found.take(1), unticked = series(9).id)
    },
    "track-nothing-new" to { Page(ScanState.Over(0, 0, 0), emptyList(), missed.take(2)) },
    "track-ready" to {
        Page(
            scan = ScanState.Over(0, 16, 1),
            tracked = emptyList(),
            missed = missed,
            ready = someReady,
            toCheck = found.take(1),
            unticked = series(11).id,
            to = TrackTo(off = setOf(KITSU)),
            of = "Reading",
        )
    },
    "track-ready-selection" to {
        val picked = someReady.take(3)
        Page(ScanState.Over(0, 3, 0), emptyList(), emptyList(), picked, of = "5 series", hidden = 2)
    },
    "track-ready-running" to
        { Page(ScanState.Running(0, 89), emptyList(), emptyList(), of = "A category with a long name") },
    "track-ready-none" to {
        val off = TrackTo(off = setOf(ANILIST, MAL))
        Page(ScanState.Over(0, 3, 0), emptyList(), emptyList(), someReady.drop(6).take(3), to = off, of = "Reading")
    },
    "track-ready-private" to {
        val to = TrackTo(isPrivate = true)
        Page(ScanState.Over(0, 16, 0), emptyList(), emptyList(), someReady, to = to, of = "Reading")
    },
    "track-check-private" to {
        val to = TrackTo(isPrivate = true)
        Page(ScanState.Over(0, 0, 24), emptyList(), missed, toCheck = found, to = to)
    },
    "track-ready-beside" to { Page(ScanState.Over(16, 1, 0), someTracked.drop(1), missed, ready) },
    "track-ready-trackers" to { ToPick(TrackTo()) },
    "track-ready-trackers-private" to { ToPick(TrackTo(off = setOf(KITSU), isPrivate = true)) },
    "track-page-none" to { Page(ScanState.None, emptyList(), emptyList(), of = "Reading") },
)

@Composable
private fun ToPick(to: TrackTo) {
    val trackers = LocalContext.current.appGraph.trackerManager
    Column(Modifier.fillMaxSize().background(lookColors.bg).padding(24.dp)) {
        TrackersToPick(listOf(MAL, ANILIST, KITSU).map { trackers.get(it)!! }, to) {}
    }
}

/** For what is behind a door [of] a scope, or for the library. */
@Composable
private fun Page(
    scan: ScanState,
    tracked: List<ScanResults.Tracked>,
    missed: List<ScanResults.Missed>,
    ready: List<ScanResults.Ready> = emptyList(),
    atWork: Set<Long> = emptySet(),
    isWithoutMangaBaka: Boolean = false,
    toCheck: List<ScanResults.ToCheck> = emptyList(),
    unticked: Long? = null,
    to: TrackTo = TrackTo(),
    of: String? = null,
    hidden: Int = 0,
) {
    val graph = LocalContext.current.appGraph
    val trackers = graph.trackerManager
    val state = remember {
        val own = listOf(ANILIST, MAL, KITSU).map { MihonTracker(trackers.get(it)!!, graph.trackPreferences) }
        val lists = TrackLists(own, TimeZone.UTC) { trackers.get(it)!!.name }
        val now = TrackNow(
            scan = scan,
            results = ScanResults(tracked, ready, toCheck, missed),
            today = Shelf.now.toLocalDateTime(TimeZone.UTC).date,
            atWork = atWork,
            isWorking = true,
            readTo = read,
            to = to,
        )
        val first = listOf(lists.tracked(now, emptyList()), lists.ready(now, emptyList()))
            .let { if (of == null) it else it.asReversed() }
        val all = first + listOf(lists.check(now, emptyList()), lists.notTracked(now, emptyList()))
        TrackPageState(
            view = TrackView(emptyList(), since = 0, door = if (of == null) null else 1, hidden = hidden),
            scan = scan,
            lists = all.filter { it.count > 0 || (scan is ScanState.Running && it === first.first()) },
            isWithoutMangaBaka = isWithoutMangaBaka,
            readyOn = lists.readyOn(now),
            checkOn = lists.checkOn(now),
            to = to,
        )
    }
    TrackPage(
        state = state,
        scope = of ?: "Library",
        tracker = trackers::get,
        onOpen = {},
        onAct = { _, _ -> },
        onStart = {},
        onCancel = {},
        onMangaBaka = {},
        onHold = {},
        navigateUp = {},
        snackbars = remember { SnackbarHostState() },
        choices = ReadyChoices.Choices(listOfNotNull(unticked).associateWith { false }),
    )
}
