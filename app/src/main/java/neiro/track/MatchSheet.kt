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
    nameOf: (Long) -> String,
    trackersOf: (Match) -> List<Tracker>,
    onPick: (Match, isPrivate: Boolean) -> Unit,
    onNone: () -> Unit,
    onDismissRequest: () -> Unit,
) = AdaptiveSheet(onDismissRequest = onDismissRequest) {
    val state by list.state.collectAsStateWithLifecycle()
    MatchContent(state, manga, nameOf, list::search, list::searchOn, list::retry, trackersOf, onPick, onNone)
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
        nameOf = { context.appGraph.trackerManager.get(it)?.name.orEmpty() },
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
 * [trackersOf] it. Without
 * [onSearchOn] and [onNone] there is only the one tracker.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MatchContent(
    state: MatchList.State?,
    manga: Manga?,
    nameOf: (Long) -> String,
    onSearch: (String) -> Unit,
    onSearchOn: ((Long?) -> Unit)?,
    onRetry: () -> Unit,
    trackersOf: (Match) -> List<Tracker>,
    onPick: (Match, isPrivate: Boolean) -> Unit,
    onNone: (() -> Unit)?,
) {
    val title = stringResource(MR.strings.neiro_tracking_which)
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
        // The other looks have theirs on every sheet
        if (!isTablet && LocalLook.current == Look.MATERIAL) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                BottomSheetDefaults.DragHandle(Modifier.clearAndSetSemantics {})
            }
        }
        Head(title, manga, Modifier.padding(top = if (isTablet) 20.dp else 4.dp))
        TitleField(state?.words ?: manga?.title.orEmpty(), onSearch)
        updateTransition(state to results, label = "results").Crossfade(
            Modifier.weight(1f).fillMaxWidth(),
            animationSpec = lookMotion.swap,
            contentKey = { (state, results) -> Triple(state?.trackerId, results::class, state?.words) },
        ) { (state, results) ->
            val tracker = state?.trackerId?.let(nameOf)
            when (results) {
                MatchList.Results.Searching -> Searching(tracker)
                is MatchList.Results.Found -> Found(results.matches, tracker, trackersOf, onPick)
                MatchList.Results.NoMatch, MatchList.Results.NoAnswer -> Nothing(
                    state = state!!,
                    tracker = tracker,
                    firstTracker = nameOf(state.firstTracker),
                    onRetry = onRetry.takeIf { results == MatchList.Results.NoAnswer },
                    onSearchOn = onSearchOn,
                )
            }
        }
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

/** How high a sheet can be without going up under the clock, some of the page over it. */
@Composable
private fun underClock(): Dp {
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

/** [baka] where MangaBaka did it, else [other]; said when it changes. */
@Composable
private fun Source(baka: String, other: String?, modifier: Modifier = Modifier, isWorking: Boolean = false) =
    Box(modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        if (other == null) {
            BakaWords(baka, isWorking = isWorking)
        } else {
            WorkingWords(other, isWorking)
        }
    }

@Composable
private fun Searching(tracker: String?) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = false)
        .padding(horizontal = appLook.margin, vertical = 12.dp),
) {
    Source(
        stringResource(MR.strings.neiro_tracking_searching),
        tracker?.let { stringResource(MR.strings.neiro_tracking_searching_on, it) },
        isWorking = true,
    )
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
    tracker: String?,
    trackersOf: (Match) -> List<Tracker>,
    onPick: (Match, isPrivate: Boolean) -> Unit,
) = ScrollbarLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 12.dp)) {
    item {
        Source(
            stringResource(MR.strings.neiro_tracking_found_by),
            tracker?.let { stringResource(MR.strings.neiro_tracking_found_on, it) },
            Modifier.padding(horizontal = appLook.margin).padding(bottom = 9.dp),
        )
    }
    itemsIndexed(matches) { _, match ->
        HoldToTrack(remember(match) { trackersOf(match) }, onTrack = { onPick(match, true) }) { hold ->
            FoundRow(match, hold) { onPick(match, false) }
        }
    }
}

@Composable
private fun FoundRow(match: Match, hold: Hold?, onClick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .combinedClickable(
            role = Role.Button,
            onClickLabel = stringResource(MR.strings.action_track),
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
    tracker: String?,
    firstTracker: String,
    onRetry: (() -> Unit)?,
    onSearchOn: ((Long?) -> Unit)?,
) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = appLook.margin, vertical = 72.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    val isSilent = onRetry != null
    Source(
        stringResource(if (isSilent) MR.strings.neiro_tracking_silent else MR.strings.neiro_tracking_no_match),
        tracker?.let {
            val words = if (isSilent) MR.strings.neiro_tracking_not_answered else MR.strings.neiro_tracking_not_found_on
            stringResource(words, it)
        },
        Modifier.padding(bottom = 8.dp),
    )
    onRetry?.let { Word(stringResource(MR.strings.action_retry), it, color = lookColors.accent) }
    if (onSearchOn == null) return@Column
    val other = state.firstTracker.takeIf { tracker == null }
    val name = if (other == null) MANGABAKA else firstTracker
    Word(
        stringResource(MR.strings.neiro_tracking_search_on, name),
        onClick = { onSearchOn(other) },
        color = lookColors.accent,
    )
}

/** Its name, whatever the language. */
private const val MANGABAKA = "MangaBaka"
private const val BLANK = 4

/** Room for the top edge some looks give a sheet. */
private val SHEET_OVER = 40.dp
