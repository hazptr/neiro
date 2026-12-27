package neiro.pictures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.dp
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.preference.PreferenceManager
import eu.kanade.presentation.browse.components.BrowseSourceComfortableGrid
import eu.kanade.presentation.browse.components.BrowseSourceList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.BrowseSourceRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.rememberNavigator
import neiro.discover.Suggestion
import neiro.discover.TryNextSeries
import neiro.home.TryNextActions
import neiro.home.TryNextRow
import neiro.home.rememberTryNextTray
import neiro.library.SeriesKey
import neiro.names.NamesGraph
import neiro.story.storyOf
import neiro.track.AskOffer
import neiro.track.AskedBy
import neiro.track.AutoTracking.Pick
import neiro.track.AutoTrackingGraph
import neiro.track.Found
import neiro.track.FoundOn
import neiro.track.Listed
import org.robolectric.RuntimeEnvironment
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.presentation.core.components.material.Scaffold
import kotlin.time.Clock

private fun found(title: String, cover: String, vararg on: FoundOn) = Found(
    at = Shelf.now,
    about = 0,
    title = title,
    people = listOf("Jules Verne", "1870"),
    cover = cover,
    trackers = on.toList(),
)

private fun there(id: Long, listed: Listed? = null) = FoundOn(id, FoundOn.State.THERE, "$id", listed)

/** One is on the user's list already. */
internal val askNew = found(
    "Vingt mille lieues sous les mers",
    "https://neiro.invalid/cover/0",
    there(1, Listed(status = 3, place = 8.0)),
    there(2),
    there(7),
)
internal val askOne = found(Shelf.reading.title, "https://neiro.invalid/cover/0", there(2))

/** More trackers than fit beside each other, two without an entry, a long name and no cover. */
internal val askSome = found(
    Shelf.long.title,
    "",
    there(1),
    FoundOn(2, FoundOn.State.NOT_FOUND),
    there(7, Listed(status = 0, place = 112.5)),
    FoundOn(3, FoundOn.State.NO_ANSWER),
    there(4),
)

/** Logged in to the trackers with [ids], as long as this is shown. */
@Composable
private fun LoggedIn(ids: List<Long>, content: Screen) {
    val trackers = RuntimeEnvironment.getApplication().appGraph.trackerManager
    remember { ids.forEach { trackers.get(it)!!.saveCredentials("reader", "secret") } }
    DisposableEffect(Unit) { onDispose { ids.forEach { trackers.get(it)!!.saveCredentials("", "") } } }
    content()
}

/** The series' page, on the trackers of [picks]. */
@Composable
internal fun Row(picks: List<Pick>, content: Screen) = LoggedIn(picks.map { it.trackerId }) {
    val preferences = PreferenceManager.getDefaultSharedPreferences(LocalContext.current)
    val key = Preference.appStateKey("neiro_tracking_picked")
    remember { preferences.edit().putString(key, Json.encodeToString(mapOf(Shelf.reading.id to picks))).commit() }
    DisposableEffect(Unit) { onDispose { preferences.edit().remove(key).commit() } }
    content()
}

/** The series' page with [found] in the tray, or left alone. */
@Composable
internal fun Offered(found: Found, isOpen: Boolean = true, isSelected: Boolean = true, content: Screen) =
    LoggedIn(found.trackers.map { it.trackerId }) {
        val series = if (found === askSome) Shelf.long else Shelf.reading
        val model = storyOf(series.id)
        LaunchedEffect(model.isKnown) {
            if (!model.isKnown) return@LaunchedEffect
            val tracking = model.tracking!!
            val offer = AskOffer(series, place = 14.0.takeIf { series === Shelf.reading }, found, AskedBy.OPENING)
            if (!isSelected) found.trackers.forEach { offer.toggle(it.trackerId) }
            tracking.open(offer) { tracking.jump() }
            if (isOpen) return@LaunchedEffect
            withFrameNanos {}
            tracking.close()
        }
        content()
    }

/** [content] in the window that has the focus, which none has here: nothing comes up under a dialog. */
@Composable
private fun InFront(content: Screen) {
    val window = LocalWindowInfo.current
    val focused = remember(window) {
        object : WindowInfo by window {
            override val isWindowFocused = true
        }
    }
    CompositionLocalProvider(LocalWindowInfo provides focused, content = content)
}

/** Has [askNew] known for the series [mangaId], which is added then. */
@Composable
private fun Added(mangaId: Long) {
    val context = LocalContext.current
    Later {
        val graph = context.metroGraph<AutoTrackingGraph>()
        val manga = context.metroGraph<NamesGraph>().getManga.await(mangaId)!!
        val trackers = askNew.trackers.map { graph.askTracking.tracker(it.trackerId)!! }
        graph.askTracking.keep(
            manga,
            askNew.copy(at = Clock.System.now(), about = graph.askTracking.aboutOf(manga, trackers)),
        )
        graph.autoTracking.onAdded(mangaId)
    }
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

@Composable
internal fun AskInBrowse(mode: LibraryDisplayMode) = LoggedIn(askNew.trackers.map { it.trackerId }) {
    val series = remember {
        MutableStateFlow(PagingData.from((0..17).map { MutableStateFlow(Shelf.series(it)).asStateFlow() }))
    }
        .collectAsLazyPagingItems()
    CompositionLocalProvider(LocalNavigator provides rememberNavigator(BrowseSourceRoute(1, null))) {
        InFront {
            Scaffold { padding ->
                if (mode == LibraryDisplayMode.List) {
                    BrowseSourceList(series, padding, {}, {})
                } else {
                    BrowseSourceComfortableGrid(series, GridCells.Adaptive(128.dp), padding, {}, {})
                }
                Added(Shelf.series(4).id)
            }
        }
    }
}

/** Try next, with a series of it just added. */
@Composable
internal fun AskAtHome() = LoggedIn(askNew.trackers.map { it.trackerId }) {
    InFront {
        Scaffold { padding ->
            val scroll = rememberScrollState()
            val row = remember {
                (4..10).map { at ->
                    val series = Shelf.series(at)
                    TryNextSeries(
                        series.id,
                        SeriesKey(series.source, series.url),
                        series.title,
                        series.asMangaCover(),
                        TryNextSeries.Reason.Like(Suggestion(listOf(series), listOf(Shelf.reading))),
                    )
                }
            }
            val tray = rememberTryNextTray(row, scroll, padding.calculateBottomPadding()) {}
            val actions = remember(tray) { tray.holding(TryNextActions({}, {}, {}, {})) }
            Column(Modifier.fillMaxSize().verticalScroll(scroll).onPlaced { tray.page = it }) {
                TryNextRow(row, tray, actions)
            }
            LaunchedEffect(tray) { actions.add((row[1].reason as TryNextSeries.Reason.Like).suggestion) }
            Added(row[1].mangaId)
        }
    }
}
