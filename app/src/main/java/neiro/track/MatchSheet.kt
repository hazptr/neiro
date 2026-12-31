package neiro.track

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.ui.manga.track.TrackerSearchRoute
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Search
import mihon.presentation.core.util.isTabletUi
import neiro.look.Hold
import neiro.look.LocalCoversFly
import neiro.look.LocalLook
import neiro.look.Look
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookField
import neiro.look.lookMotion
import neiro.network.OnReturn
import neiro.story.Quiet
import neiro.story.Word
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.i18n.stringResource

/** [MatchContent] over the page of [manga]; its [list] is made and kept there. */
@Composable
internal fun MatchSheet(
    list: MatchList,
    manga: Manga,
    tracker: (Long) -> Tracker?,
    trackersOf: (Match) -> List<Tracker>,
    onPick: (Match, isPrivate: Boolean) -> Unit,
    onNone: () -> Unit,
    onDismissRequest: () -> Unit,
) = AdaptiveSheet(onDismissRequest = onDismissRequest) {
    val state by list.state.collectAsStateWithLifecycle()
    MatchContent(state, manga, tracker, list::search, list::searchOn, list::retry, trackersOf, onPick, onNone)
}

/** The search of one tracker from the tracking sheet, in place of Mihon's. */
@Composable
fun MatchScreen(route: TrackerSearchRoute, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tracking = remember(route) { context.metroGraph<AutoTrackingGraph>().seriesTrackings.of(route.mangaId, scope) }
    val list = remember(tracking) { tracking.list(scope, only = route.serviceId) }
    val manga by produceState<Manga?>(null, tracking) { value = tracking.manga() }
    val state by list.state.collectAsStateWithLifecycle()
    MatchContent(
        state = state,
        manga = manga,
        tracker = context.appGraph.trackerManager::get,
        onSearch = list::search,
        onSearchOn = null,
        onRetry = list::retry,
        trackersOf = { listOfNotNull(context.appGraph.trackerManager.get(route.serviceId)) },
        onPick = { match, isPrivate ->
            tracking.trackOn(route.serviceId, match, isPrivate)
            onDone()
        },
        onNone = null,
    )
}

/**
 * Which entry [manga] is: what was found for its name, which can be changed, and a tap on one tracks it, on
 * [trackersOf] it. Without [onSearchOn] and [onNone] there is only the one tracker.
 */
@Composable
internal fun MatchContent(
    state: MatchList.State?,
    manga: Manga?,
    tracker: (Long) -> Tracker?,
    onSearch: (String) -> Unit,
    onSearchOn: ((Long?) -> Unit)?,
    onRetry: () -> Unit,
    trackersOf: (Match) -> List<Tracker>,
    onPick: (Match, isPrivate: Boolean) -> Unit,
    onNone: (() -> Unit)?,
) {
    val title = stringResource(MR.strings.action_track)
    val isTablet = isTabletUi()
    val results = state?.results ?: MatchList.Results.Searching
    Column(
        Modifier
            // As high whatever it finds
            .heightIn(max = if (isTablet) 620.dp else underClock())
            .fillMaxHeight()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(if (isTablet) WindowInsetsSides.Vertical else WindowInsetsSides.Bottom),
            )
            .semantics { paneTitle = title },
    ) {
        if (!isTablet) MaterialHandle()
        Head(title, manga, Modifier.padding(top = if (isTablet) 20.dp else 4.dp))
        MatchResults(
            state,
            words = state?.words ?: manga?.title.orEmpty(),
            pickLabel = title,
            onSearch,
            onRetry,
            onPick,
            Modifier.weight(1f),
            tracker,
            trackersOf,
            onSearchOn,
        )
        if (onNone != null && results is MatchList.Results.Found) {
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(lookColors.rule))
            Word(
                stringResource(MR.strings.neiro_tracking_none),
                onNone,
                Modifier.fillMaxWidth().heightIn(min = 60.dp),
            )
        }
    }
}

/**
 * The field for the [words] searched for and what was found for them; a tap on one is [onPick], called [pickLabel].
 * [trackersOf] one it can be tracked on with a long press.
 */
@Composable
internal fun MatchResults(
    state: MatchList.State?,
    words: String,
    pickLabel: String,
    onSearch: (String) -> Unit,
    onRetry: () -> Unit,
    onPick: (Match, isPrivate: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tracker: (Long) -> Tracker? = { null },
    trackersOf: (Match) -> List<Tracker> = { emptyList() },
    onSearchOn: ((Long?) -> Unit)? = null,
) = Column(modifier) {
    val now = state?.results ?: MatchList.Results.Searching
    if ((now as? MatchList.Results.NoAnswer)?.isOffline == true) OnReturn(onRetry)
    TitleField(words, onSearch)
    updateTransition(state to now, label = "results").Crossfade(
        Modifier.weight(1f).fillMaxWidth(),
        animationSpec = lookMotion.swap,
        contentKey = { (state, results) -> Triple(state?.trackerId, results::class, state?.words) },
    ) { (state, results) ->
        val on = state?.trackerId?.let(tracker)
        when (results) {
            MatchList.Results.Searching -> Searching(on)

            is MatchList.Results.Found -> Found(results.matches, on, pickLabel, trackersOf, onPick)

            MatchList.Results.NoMatch, is MatchList.Results.NoAnswer -> Nothing(
                state = state!!,
                tracker = on,
                firstTracker = tracker(state.firstTracker)?.name.orEmpty(),
                noAnswer = results as? MatchList.Results.NoAnswer,
                onRetry = onRetry,
                onSearchOn = onSearchOn,
            )
        }
    }
}

/** Material's handle of a phone's sheet. The other looks have theirs on every sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaterialHandle() {
    if (LocalLook.current != Look.MATERIAL) return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BottomSheetDefaults.DragHandle(Modifier.clearAndSetSemantics {})
    }
}

/** How high a sheet can be without going up under the clock, some of the page over it. */
@Composable
internal fun underClock(): Dp {
    val clock = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    return with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } - clock - SHEET_OVER
}

@Composable
private fun Head(title: String, manga: Manga?, modifier: Modifier) = Row(
    modifier.padding(horizontal = appLook.margin).padding(bottom = 10.dp).heightIn(min = 72.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val cover = Modifier.width(48.dp).clearAndSetSemantics {}
    if (manga == null) {
        Spacer(cover)
    } else {
        CompositionLocalProvider(LocalCoversFly provides false) {
            appLook.cover(manga.asMangaCover(), manga.title, cover)
        }
    }
    Text(
        text = title,
        modifier = Modifier.weight(1f).semantics { heading() },
        color = lookColors.ink,
        style = appLook.fitted(MaterialTheme.typography.titleLarge, title),
    )
}

@Composable
private fun TitleField(words: String, onSearch: (String) -> Unit) {
    var text by rememberSaveable(words) { mutableStateOf(words) }
    var isFocused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val look = lookField(isFocused)
    val style = MaterialTheme.typography.bodyLarge
    val label = stringResource(MR.strings.action_search)
    val ground = look?.container ?: MaterialTheme.colorScheme.surfaceContainerHighest
    TextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = appLook.margin)
            .then(look?.modifier ?: Modifier)
            .onFocusChanged { isFocused = it.isFocused }
            .semantics { contentDescription = label },
        textStyle = appLook.fitted(style, text),
        leadingIcon = { Icon(MaterialSymbols.Rounded.Search, contentDescription = null, tint = lookColors.mid) },
        singleLine = true,
        shape = look?.shape ?: RoundedCornerShape(26.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                onSearch(text)
                focus.clearFocus()
            },
        ),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = ground,
            unfocusedContainerColor = ground,
        ),
    )
}

/** Whose results are under it, the [tracker]'s or MangaBaka's; said when it changes. */
@Composable
private fun Source(tracker: Tracker?, modifier: Modifier = Modifier, isWorking: Boolean = false) {
    val name = tracker?.name ?: MANGABAKA
    LogoWords(
        words = if (isWorking) stringResource(MR.strings.neiro_tracking_searching, name) else name,
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        tracker = tracker,
        isWorking = isWorking,
    )
}

@Composable
private fun Searching(tracker: Tracker?) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = false)
        .padding(horizontal = appLook.margin, vertical = 12.dp),
) {
    Source(tracker, isWorking = true)
    val ground = lookColors.ink.copy(alpha = 0.09f)
    val shape = lookCoverShape(MaterialTheme.shapes.small)
    val bar = lookCoverShape(MaterialTheme.shapes.extraSmall)
    Spacer(Modifier.height(9.dp))
    repeat(BLANK) {
        Row(
            Modifier.padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.size(60.dp, 84.dp).background(ground, shape))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Spacer(Modifier.fillMaxWidth(0.7f).height(14.dp).background(ground, bar))
                Spacer(Modifier.fillMaxWidth(0.4f).height(14.dp).background(ground, bar))
            }
        }
    }
}

@Composable
private fun Found(
    matches: List<Match>,
    tracker: Tracker?,
    pickLabel: String,
    trackersOf: (Match) -> List<Tracker>,
    onPick: (Match, isPrivate: Boolean) -> Unit,
) = ScrollbarLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp)) {
    item { Source(tracker, Modifier.padding(horizontal = appLook.margin).padding(bottom = 9.dp)) }
    itemsIndexed(matches) { _, match ->
        HoldToTrack(remember(match) { trackersOf(match) }, onTrack = { onPick(match, true) }) { hold ->
            FoundRow(match, pickLabel, hold) { onPick(match, false) }
        }
    }
}

@Composable
private fun FoundRow(match: Match, pickLabel: String, hold: Hold?, onClick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .combinedClickable(
            role = Role.Button,
            onClickLabel = pickLabel,
            onLongClickLabel = hold?.label,
            onLongClick = hold?.run,
            onClick = onClick,
        )
        .padding(horizontal = appLook.margin, vertical = 9.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    EntryCover(match, 60.dp)
    Column(Modifier.weight(1f)) {
        Text(
            text = match.title,
            color = lookColors.ink,
            style = appLook.fitted(MaterialTheme.typography.titleMedium, match.title),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        val facts = factsOf(match)
        if (facts.isNotEmpty()) Quiet(facts, Modifier.padding(top = 2.dp))
    }
}

/** Nothing there, or with [onRetry] no answer, and where else to look. */
@Composable
private fun Nothing(
    state: MatchList.State,
    tracker: Tracker?,
    firstTracker: String,
    noAnswer: MatchList.Results.NoAnswer?,
    onRetry: () -> Unit,
    onSearchOn: ((Long?) -> Unit)?,
) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = appLook.margin, vertical = 12.dp),
) {
    Source(tracker)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val words = when (noAnswer?.isUnreached) {
            null -> stringResource(MR.strings.no_results_found)
            true -> stringResource(MR.strings.exception_unknown_host, tracker?.name ?: MANGABAKA)
            false -> stringResource(MR.strings.neiro_live_failed)
        }
        Text(
            text = words,
            modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            color = lookColors.ink,
            style = appLook.fitted(MaterialTheme.typography.bodyMedium, words),
            textAlign = TextAlign.Center,
        )
        if (noAnswer != null) Word(stringResource(MR.strings.action_retry), onRetry, color = lookColors.accent)
        if (onSearchOn == null) return@Column
        val other = state.firstTracker.takeIf { tracker == null }
        Word(
            stringResource(MR.strings.neiro_tracking_search_on, if (other == null) MANGABAKA else firstTracker),
            onClick = { onSearchOn(other) },
            color = lookColors.accent,
        )
    }
}

private const val BLANK = 4

/** Room for the top edge some looks give a sheet. */
private val SHEET_OVER = 40.dp
