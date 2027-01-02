package neiro.track

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Block
import mihon.icons.materialsymbols.rounded.FormatListNumbered
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.PlaylistRemove
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Sync
import neiro.look.LookMenuBox
import neiro.look.LookMenuItem
import neiro.look.Word
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookMotion
import neiro.look.uncovered
import neiro.network.OnReturn
import neiro.story.HEADER_COVER
import neiro.story.SeriesOpening
import neiro.story.Story
import neiro.story.StoryView
import neiro.tray.WorkLine
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What stands right under the cover: one row, with Track or the trackers a series is on, and the popup that opens over it.
 * Only their room is there until the page is.
 */
@Composable
internal fun UnderCover(story: Story) {
    val page = story.tracking
    val view = story.view
    val hasRoom = (story.manga.favorite && story.model.canTrack) || story.model.tracks.isNotEmpty()
    val slot = view.trackSlot(hasRoom)
    LaunchedEffect(slot, page) { slot.raise(page) { view.across } }
    val state = if (page.isIn) page.state.collectAsStateWithLifecycle().value else null
    // What is behind the popup comes when that is gone
    val isFree = page.popup == null
    LaunchedEffect(state, hasRoom, isFree) {
        if (page.isIn && isFree) {
            view.untilStill()
            slot.row.show(if (state == null) hasRoom else state != TrackState.Nothing, view::moveHeader)
        }
    }
    if (!slot.row.isListed && page.popup == null) return

    val margin = appLook.margin
    val context = LocalContext.current.applicationContext
    val popup = page.popup
    val navigator = LocalNavigator.current
    val automatically = { navigator.push(TrackAutomaticallyRoute) }
    Layout(
        contents = listOf(
            {
                val isCovered = popup != null && page.isOpen
                val covered = if (isCovered) Modifier.clearAndSetSemantics {} else Modifier
                if (slot.row.isListed) {
                    Box(
                        // Gone before the popup's ground reaches its foot
                        covered.graphicsLayer { alpha = if (popup == null) 1f else 1 - slot.share(page) }
                            .then(slot.row.modifier())
                            .padding(top = ROW_TOP)
                            .heightIn(min = ROW)
                            .fillMaxWidth(),
                    ) { TrackRow(story, state) }
                }
            },
            {
                if (popup != null) {
                    TrackPopupPanel(
                        popup = popup,
                        state = state,
                        manga = story.manga,
                        tracker = page::tracker,
                        cover = { (margin + HEADER_COVER / 2).toPx() },
                        share = { slot.share(page) },
                        actions = popupActions(story, popup, context, automatically),
                        modifier = view.touches.onTray.uncovered(0.dp) { slot.share(page) },
                    )
                }
            },
        ),
        modifier = Modifier.fillMaxWidth().onPlaced { slot.at = it },
    ) { (rows, popups), constraints ->
        val wide = Constraints(maxWidth = constraints.maxWidth)
        val row = rows.firstOrNull()?.measure(wide)
        val panel = popups.firstOrNull()?.measure(wide)
        slot.closed = row?.height ?: 0
        slot.openAt = POPUP_TOP.roundToPx()
        slot.open = if (panel == null) 0 else (POPUP_TOP + POPUP_AFTER).roundToPx() + panel.height
        layout(constraints.maxWidth, maxOf(slot.closed, slot.open)) {
            row?.placeRelative(0, 0)
            panel?.placeRelative(0, POPUP_TOP.roundToPx())
        }
    }
}

/** [automatically] opens the question whether the library is tracked. */
private fun popupActions(story: Story, popup: TrackPopup, context: Context, automatically: () -> Unit) = PopupActions(
    onSearch = story.tracking::openList,
    onTrack = { isPrivate ->
        val tracking = story.tracking.tracking
        when (popup) {
            is TrackPopup.Named -> tracking.track(popup, isPrivate)
            is TrackPopup.Same -> tracking.track(popup.match, isPrivate, popup.trackerIds, context::sayNotPrivate)
            is TrackPopup.Status, TrackPopup.Score -> Unit
        }
        story.foldPopup()
    },
    onSkip = {
        if (popup is TrackPopup.Named) story.tracking.tracking.skip(popup)
        story.foldPopup()
    },
    onStatus = {
        story.tracking.tracking.setStatus(it, context::sayLeft, context::sayRefused)
        story.shutPopup()
    },
    onScore = {
        story.tracking.tracking.setScore(it, context::sayLeft, context::sayRefused)
        story.shutPopup()
    },
    onClose = story::shutPopup,
    more = if (story.tracking.question == null) {
        emptyList()
    } else {
        listOfNotNull(
            LookMenuItem(MR.strings.neiro_track_library, MaterialSymbols.Rounded.Sync) {
                story.shutPopup()
                automatically()
            }.takeIf { story.tracking.tracking.canBeAutomatic },
            LookMenuItem(MR.strings.neiro_tracking_dont_ask, MaterialSymbols.Rounded.Block) {
                story.shutPopup()
                story.tracking.tracking.askNoMore()
            },
        )
    },
)

private fun Context.sayNotPrivate(names: List<String>) = sayLeft(MR.strings.neiro_tracking_not_private, names)

private fun Context.sayNotChanged(names: List<String>) = sayLeft(MR.strings.neiro_tracking_not_changed, names)

private fun Context.sayLeft(what: StringResource, names: List<String>) = say(stringResource(what, names.joinToString()))

private fun Context.sayRefused(name: String, said: String) = say("$name: $said")

/** The change ran on another thread, where Android takes no toast. */
private fun Context.say(words: String) = ContextCompat.getMainExecutor(this).execute { toast(words, Toast.LENGTH_LONG) }

private fun Story.openPopup(popup: TrackPopup, isUnasked: Boolean = false) {
    if (tracking.popup != null) return
    tracking.open(popup, isUnasked)
    view.track?.move(tracking, view::moveHeader)
}

/** The user is done with the popup, if only by doing something else. */
private fun Story.shutPopup() {
    tracking.answered()
    foldPopup()
}

private fun Story.foldPopup() {
    if (!tracking.isOpen) return
    tracking.shut()
    moveShut()
}

/** A tap beside the popup. Returns whether that is all it does. */
private fun Story.tappedBeside(): Boolean {
    val tap = TapBeside.of(tracking.isOpen, tracking.isUnasked, isSeen = view.track?.isSeen == true)
    if (tap.closes) shutPopup()
    return tap.isAll
}

private fun Story.moveShut() = view.track?.move(tracking, view::moveHeader) ?: tracking.gone()

private fun Story.closeList() {
    val hasPopup = tracking.isOpen
    tracking.closeList()
    if (hasPopup) moveShut()
}

/** Track: with an id in one tap, with one match by the popup, else from the list. */
private fun Story.track(state: TrackState.Untracked) {
    val lookup = state.lookup
    when {
        state.isOneTap -> tracking.tracking.track()
        lookup is Lookup.One -> openPopup(TrackPopup.Same(lookup.match, lookup.trackerIds))
        else -> tracking.openList()
    }
}

/** Starts the tracking of a page once that is there, has it ask by itself when it is time to, and shows its sheets. */
@Composable
internal fun TrackingOnPage(story: Story) {
    val page = story.tracking
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val window = LocalWindowInfo.current
    val shown by rememberUpdatedState(story)
    LaunchedEffect(page, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val view = shown.view
            val _ = snapshotFlow { SeriesOpening.move?.isMoving != true && view.arrival.isIn }.first { it }
            // What the page has put off to its first frames is over then
            repeat(STILL_FRAMES) { withFrameNanos {} }
            page.start()
            launch { countOnceSeen(page, view) }
            val moment = AskMoment(view.touches)
            page.state.collectLatest { state ->
                moment.follow(state)
                val question = state?.asks
                val open = page.popup.takeIf { page.isOpen }
                when {
                    state == null -> return@collectLatest

                    open is TrackPopup.Named && question is TrackPopup.Named -> page.update(question)

                    // It is tracked by now, or nobody is to be asked any more
                    open is TrackPopup.Named || (open is TrackPopup.Same && state !is TrackState.Untracked) ->
                        shown.foldPopup()
                }
                if (question == null || page.hasAsked) return@collectLatest
                // The dialog it was added from may still be closing
                val _ = withTimeoutOrNull(CLOSING) { snapshotFlow { window.isWindowFocused }.first { it } }
                val isAlone = window.isWindowFocused && !shown.state.isAnySelected && page.matches == null
                if (!moment.isNow(isAlone, view.scrolled())) return@collectLatest
                launch {
                    view.touches.moves {
                        shown.openPopup(question, isUnasked = true)
                        val _ = snapshotFlow { view.across.isMoving }.first { !it }
                    }
                }
            }
        }
    }
    val state by page.state.collectAsStateWithLifecycle()
    // The list over it asks for itself, and what it finds stands here too
    if ((state as? TrackState.Untracked)?.lookup == Lookup.Offline && page.matches == null) {
        OnReturn(page.tracking::lookAgain)
    }
    BackHandler(enabled = page.isOpen && !page.isUnasked) { story.shutPopup() }
    SideEffect { story.view.touches.onTap = { story.tappedBeside() } }
    // A chapter was held
    val isAnySelected = story.state.isAnySelected
    LaunchedEffect(isAnySelected) { if (isAnySelected) story.shutPopup() }
    page.matches?.let { list ->
        MatchSheet(
            list = list,
            manga = story.manga,
            tracker = page::tracker,
            trackersOf = page.tracking::trackersOf,
            onPick = { match, isPrivate ->
                page.tracking.track(match, isPrivate, onLeft = context::sayNotPrivate)
                story.closeList()
            },
            onNone = {
                page.tracking.noneOfThese()
                story.closeList()
            },
            onDismissRequest = story::closeList,
        )
    }
    if (page.isStopping) StopTracking(page)
}

/** The trackers of a popup that came by itself count as asked about once that was in sight for a second. */
private suspend fun countOnceSeen(page: PageTracking, view: StoryView) =
    snapshotFlow { page.question?.trackerIds }.collectLatest { trackers ->
        if (trackers == null) return@collectLatest
        var seen = Duration.ZERO
        while (seen < SEEN) {
            delay(LOOK_AGAIN)
            seen = if (view.track?.isSeen == true) seen + LOOK_AGAIN else Duration.ZERO
        }
        page.tracking.asked(trackers)
    }

/** The row before a series is tracked: what knows it, the [trackers] its source names or MangaBaka, and [words]. */
private data class TrackLine(
    val words: String,
    val trackers: List<Tracker> = emptyList(),
    val isByBaka: Boolean = false,
    val isWorking: Boolean = false,
    /** What TalkBack says. */
    val said: String = words,
)

@Composable
private fun lineOf(state: TrackState.Untracked, page: PageTracking): TrackLine {
    val track = stringResource(MR.strings.action_track)
    val trackers = state.named.mapNotNull(page::tracker)
    if (trackers.isNotEmpty()) {
        return TrackLine(track, trackers, said = (listOf(track) + trackers.map { it.name }).joinToString())
    }
    val count = when (val lookup = state.lookup) {
        Lookup.Searching -> return TrackLine(
            stringResource(MR.strings.neiro_tracking_searching, MANGABAKA),
            isByBaka = true,
            isWorking = true,
        )

        is Lookup.One -> 1

        is Lookup.Several -> lookup.count

        Lookup.None, Lookup.Offline, Lookup.NoMatch -> return TrackLine(track)
    }
    val matches = pluralStringResource(MR.plurals.neiro_tracking_matches, count, count)
    return TrackLine(
        listOf(track, matches).dotted(),
        isByBaka = true,
        said = listOf(track, matches, MANGABAKA).joinToString(),
    )
}

/** Track, or the trackers and how it stands there. */
@Composable
private fun TrackRow(story: Story, state: TrackState?) {
    updateTransition(state, label = "tracking").Crossfade(
        animationSpec = lookMotion.swap,
        contentKey = { it?.javaClass },
    ) { shown ->
        when (shown) {
            null, TrackState.Nothing -> Spacer(Modifier.fillMaxWidth().height(ROW))
            is TrackState.Tracked -> TrackedRow(story, shown)
            is TrackState.Untracked -> UntrackedRow(story, shown)
        }
    }
}

/** All of it is one button, and only its words change. */
@Composable
private fun UntrackedRow(story: Story, state: TrackState.Untracked) {
    val line = lineOf(state, story.tracking)
    val on = state.byIds.mapNotNull(story.tracking::tracker)
    HoldToTrack(on, onTrack = { story.tracking.tracking.track(isPrivate = true) }) { hold ->
        Box(
            Modifier
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = stringResource(MR.strings.action_track),
                    onLongClickLabel = hold?.label,
                    onLongClick = hold?.run,
                    onClick = { story.track(state) },
                )
                .semantics {
                    contentDescription = line.said
                    if (line.isByBaka) liveRegion = LiveRegionMode.Polite
                },
        ) {
            Crossfade(line, Modifier.clearAndSetSemantics {}, lookMotion.swap, label = "line") { shown ->
                val isPlain = shown.trackers.isEmpty() && !shown.isByBaka
                RowParts(
                    logos = {
                        shown.trackers.forEach { TrackerLogo(it, LOGO) }
                        if (shown.isByBaka) MangaBakaFace(LOGO)
                    },
                    status = {
                        WorkingWords(
                            if (shown.isWorking) shown.words else "${shown.words} ›",
                            shown.isWorking,
                            Modifier.padding(start = if (isPlain) 0.dp else 12.dp),
                            if (isPlain || shown.isWorking) lookColors.mid else lookColors.accent,
                            MaterialTheme.typography.run { if (isPlain || shown.isWorking) bodyMedium else labelLarge },
                            maxLines = 1,
                        )
                    },
                )
            }
        }
    }
}

/** The picture of [tracker], or without one MangaBaka's, and [words], which a line runs under while it [works][isWorking]. */
@Composable
internal fun LogoWords(
    words: String,
    modifier: Modifier = Modifier,
    tracker: Tracker? = null,
    isWorking: Boolean = false,
) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    if (tracker == null) MangaBakaFace(FACE) else TrackerLogo(tracker, FACE, Modifier.clearAndSetSemantics {})
    WorkingWords(words, isWorking, Modifier.padding(start = FACE_GAP))
}

@Composable
private fun WorkingWords(
    words: String,
    isWorking: Boolean,
    modifier: Modifier = Modifier,
    color: Color = lookColors.ink,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = 2,
) = Box(modifier) {
    Text(
        text = words,
        color = color,
        style = appLook.fitted(style, words),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
    if (isWorking) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
            WorkLine(Modifier.offset(y = LINE_UNDER).fillMaxWidth())
        }
    }
}

/**
 * The trackers it is on or about to be, how it stands there, and Undo until the page is left, then the score and what
 * else there is.
 */
@Composable
private fun TrackedRow(story: Story, state: TrackState.Tracked) {
    val page = story.tracking
    val ids = state.on.map { it.trackerId }
    val (listed, waiting) = state.on.partition { it.place != null }
    val label = when {
        state.isWorking -> MR.strings.manga_tracking_tab

        state.isWaiting -> MR.strings.neiro_queue_queued

        else ->
            state.status?.label ?: state.furthest.status
                ?: if (story.work.place > 0 || story.work.last?.let { it > 0 } == true) {
                    MR.strings.reading
                } else {
                    MR.strings.plan_to_read
                }
    }
    val status = TrackedWord(stringResource(label), state.isWaiting, state.isWorking)
    val score = stringResource(MR.strings.score)
    val each = story.actions.onTracking
    val context = LocalContext.current.applicationContext
    RowParts(
        logos = { state.on.forEach { on -> page.tracker(on.trackerId)?.let { ListLogo(it, on.place != null) } } },
        status = {
            val said = buildList {
                add(stringResource(MR.strings.manga_tracking_tab))
                addAll(page.namesOf(listed.map { it.trackerId }))
                if (!state.isWaiting) add(status.word)
                addAll(page.namesOf(waiting.map { it.trackerId }))
                if (waiting.isNotEmpty() && !state.isWorking) add(stringResource(MR.strings.neiro_queue_queued))
            }.joinToString()
            StatusWord(status, said) { page.askStatus(opens = { story.openPopup(it) }, orElse = each) }
        },
        score = {
            if (state.canUndo || state.isWaiting || !page.hasScore(ids)) return@RowParts
            val points = state.points
            Word(
                if (points == null) "$score ›" else "★ ${"$points".localDigits()} ›",
                onClick = { story.openPopup(TrackPopup.Score) },
                Modifier.semantics { contentDescription = if (points == null) score else "$score $points" },
            )
        },
        baka = { if (state.canUndo && !state.isWaiting) AddedByBaka(state.adding, page, each) },
        end = {
            if (state.canUndo) {
                Word(
                    stringResource(MR.strings.neiro_action_undo),
                    onClick = { page.tracking.undo(context::sayNotChanged) },
                    Modifier.offset(x = 12.dp),
                    color = lookColors.accent,
                )
            } else {
                LookMenuBox(menuOf(page, ids, each), Modifier.offset(x = 14.dp)) { open ->
                    IconButton(onClick = open, Modifier.size(48.dp)) {
                        Icon(
                            MaterialSymbols.Rounded.MoreVert,
                            contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                            tint = lookColors.mid,
                        )
                    }
                }
            }
        },
    )
}

/** What [TrackedRow] says: a status, or that it waits for the lists. */
private data class TrackedWord(val word: String, val isWaiting: Boolean, val isWorking: Boolean)

/** [status], which opens the statuses by [onAsk] once there is one, and fades where that changes. TalkBack says [said]. */
@Composable
private fun StatusWord(status: TrackedWord, said: String, onAsk: () -> Unit) {
    var hasQueued by remember { mutableStateOf(false) }
    if (status.isWaiting && !status.isWorking) SideEffect { hasQueued = true }
    Box(
        // Else it is part of the header, which opens something else
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = said
            // Another try is no news
            if (!status.isWorking || !hasQueued) liveRegion = LiveRegionMode.Polite
            if (!status.isWaiting) {
                role = Role.Button
                onClick {
                    onAsk()
                    true
                }
            }
        },
        contentAlignment = Alignment.CenterStart,
    ) {
        updateTransition(status, label = "status").Crossfade(
            modifier = Modifier.clearAndSetSemantics {},
            animationSpec = lookMotion.swap,
            contentKey = { it.isWaiting to it.isWorking },
        ) { shown ->
            if (shown.isWaiting) {
                Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), Alignment.CenterStart) {
                    WorkingWords(shown.word, shown.isWorking, color = lookColors.mid, maxLines = 1)
                }
            } else {
                Word("${shown.word} ›", onClick = onAsk)
            }
        }
    }
}

/** The logo of [tracker], dimmed until the series is on the list there. */
@Composable
internal fun ListLogo(tracker: Tracker, isListed: Boolean, size: Dp = LOGO) {
    val shown by animateFloatAsState(if (isListed) 1f else DIMMED, lookMotion.swap, label = "logo")
    val shape = lookCoverShape(or = MaterialTheme.shapes.small)
    // It lies on the one before it, which isn't to be seen through it
    Box(Modifier.clearAndSetSemantics {}.background(if (shown < 1f) lookColors.bg else Color.Transparent, shape)) {
        TrackerLogo(tracker, size, Modifier.graphicsLayer { alpha = shown })
    }
}

private fun menuOf(page: PageTracking, on: List<Long>, each: () -> Unit) = listOfNotNull(
    LookMenuItem(MR.strings.neiro_tracking_change, MaterialSymbols.Rounded.Search, page::openList)
        .takeIf { page.isPicked(on) },
    LookMenuItem(MR.strings.manga_tracking_tab, MaterialSymbols.Rounded.FormatListNumbered, each),
    LookMenuItem(MR.strings.neiro_tracking_stop, MaterialSymbols.Rounded.PlaylistRemove) { page.isStopping = true }
        .takeIf { page.isPicked(on) },
)

/** What MangaBaka does for the other trackers, or how many it added; a tap has them [each]. */
@Composable
private fun AddedByBaka(adding: Adding?, page: PageTracking, each: () -> Unit) {
    val said = when {
        adding == null -> null
        adding.isSearching -> stringResource(MR.strings.neiro_tracking_searching, MANGABAKA)
        else -> (page.namesOf(adding.added) + stringResource(MR.strings.neiro_tracking_via, MANGABAKA)).joinToString()
    }
    val touch = if (said == null) {
        Modifier
    } else {
        Modifier.clip(MaterialTheme.shapes.extraLarge).clickable(role = Role.Button, onClick = each).semantics {
            contentDescription = said
            liveRegion = LiveRegionMode.Polite
        }
    }
    val motion = lookMotion.swap
    AnimatedContent(
        targetState = adding,
        modifier = touch.heightIn(min = 48.dp),
        transitionSpec = { fadeIn(motion) togetherWith fadeOut(motion) using null },
        contentAlignment = Alignment.CenterEnd,
        label = "added",
    ) { shown ->
        if (shown == null) return@AnimatedContent
        Box(
            Modifier.clearAndSetSemantics {}.heightIn(min = 48.dp).padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (shown.isSearching) {
                BakaAtWork()
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MangaBakaFace(BESIDE)
                    Text(
                        text = "+${shown.added.size}".localDigits(),
                        modifier = Modifier.padding(start = 6.dp),
                        color = lookColors.ink,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** MangaBaka's picture and name with the line that runs, which without room for the name is under the picture. */
@Composable
private fun BakaAtWork() = Layout(
    content = {
        MangaBakaFace(BESIDE)
        Text(MANGABAKA, color = lookColors.mid, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        WorkLine(Modifier.fillMaxWidth())
    },
    measurePolicy = object : MeasurePolicy {
        override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
            val face = measurables[0].measure(Constraints())
            val name = measurables[1].measure(Constraints())
            val nameAt = face.width + 6.dp.roundToPx()
            val hasName = constraints.maxWidth >= nameAt + name.width
            val over = if (hasName) name else face
            val line = measurables[2].measure(Constraints.fixedWidth(over.width))
            val high = maxOf(face.height, name.height)
            return layout(if (hasName) nameAt + name.width else face.width, high) {
                face.placeRelative(0, (high - face.height) / 2)
                if (hasName) name.placeRelative(nameAt, (high - name.height) / 2)
                val foot = (high + over.height) / 2 + LINE_UNDER.roundToPx()
                line.placeRelative(if (hasName) nameAt else 0, foot - line.height)
            }
        }

        override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
            measurables[0].minIntrinsicWidth(height)

        override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int) =
            measurables[0].maxIntrinsicWidth(height) + 6.dp.roundToPx() + measurables[1].maxIntrinsicWidth(height)
    },
)

/**
 * All on one line. Without the room [baka] gets as small as it can, then the logos lie over each other, and then the status
 * is cut short.
 */
@Composable
private fun RowParts(
    logos: @Composable () -> Unit,
    status: @Composable () -> Unit,
    score: @Composable () -> Unit = {},
    baka: @Composable () -> Unit = {},
    end: @Composable () -> Unit = {},
) = Layout(
    contents = listOf(logos, status, score, baka, end),
    modifier = Modifier.fillMaxWidth().height(ROW).padding(horizontal = appLook.margin),
) { (logoBoxes, statusBox, scoreBox, bakaBox, endBox), constraints ->
    val width = constraints.maxWidth
    val high = constraints.maxHeight
    val free = Constraints(maxWidth = width)
    val images = logoBoxes.map { it.measure(Constraints()) }
    val wide = images.firstOrNull()?.width ?: 0
    val gaps = (images.size - 1).coerceAtLeast(0)
    val apart = wide + 6.dp.roundToPx()
    val last = endBox.firstOrNull()?.measure(free)
    val points = scoreBox.firstOrNull()?.measure(free)
    val beside = width - (last?.width ?: 0) - (points?.width ?: 0)
    val by = bakaBox.firstOrNull()?.let {
        val room = beside - wide - gaps * apart - statusBox.first().maxIntrinsicWidth(high)
        val whole = it.maxIntrinsicWidth(high)
        it.measure(Constraints(maxWidth = if (whole <= room) whole else it.minIntrinsicWidth(high)))
    }
    val rest = beside - (by?.width ?: 0)
    val least = wide + gaps * LEAST_STEP.roundToPx()
    val name = statusBox.first().measure(Constraints(maxWidth = (rest - least).coerceAtLeast(0)))
    val step = if (gaps > 0) minOf(apart, (rest - name.width - wide).coerceAtLeast(0) / gaps) else 0
    layout(width, constraints.minHeight) {
        fun Placeable.placeAt(x: Int) = placeRelative(x, (constraints.minHeight - height) / 2)
        images.forEachIndexed { at, image -> image.placeAt(at * step) }
        val nameAt = wide + gaps * step
        name.placeAt(nameAt)
        points?.placeAt(nameAt + name.width)
        val lastAt = width - (last?.width ?: 0)
        by?.let { it.placeAt(lastAt - it.width) }
        last?.placeAt(lastAt)
    }
}

private const val STILL_FRAMES = 3
private val ROW_TOP = 12.dp
private val ROW = 48.dp
private val LOGO = 28.dp
internal const val DIMMED = 0.4f

/** How much of a logo is in sight under the next one at least. */
private val LEAST_STEP = 10.dp

private val FACE = 20.dp
private val FACE_GAP = 8.dp

/** MangaBaka's picture beside the trackers, and how far under words the line runs. */
private val BESIDE = 24.dp
internal val LINE_UNDER = 6.dp

/** Where the popup starts under the cover, and what is after it. */
private val POPUP_TOP = 14.dp
private val POPUP_AFTER = 4.dp
private val CLOSING = 500.milliseconds
private val SEEN = 1.seconds
private val LOOK_AGAIN = 100.milliseconds
