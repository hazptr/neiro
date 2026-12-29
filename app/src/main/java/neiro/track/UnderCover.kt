package neiro.track

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FormatListNumbered
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.PlaylistRemove
import mihon.icons.materialsymbols.rounded.Search
import neiro.home.HomeMenuBox
import neiro.home.HomeMenuItem
import neiro.look.SeriesOpening
import neiro.look.appLook
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.uncovered
import neiro.story.HEADER_COVER
import neiro.story.Story
import neiro.story.Word
import neiro.tray.WorkLine
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.milliseconds

/**
 * What stands right under the cover: Track or the trackers a series is on, what MangaBaka does for it, and the popup that
 * opens over both. Only their room is there until the page is.
 */
@Composable
internal fun UnderCover(story: Story) {
    val page = story.tracking
    val view = story.view
    val hasRoom = (story.manga.favorite && story.model.canTrack) || story.model.tracks.isNotEmpty()
    val slot = view.trackSlot(hasRoom)
    val state = if (page.isIn) page.state.collectAsStateWithLifecycle().value else null
    // What is behind the popup comes when that is gone
    val isFree = page.popup == null
    LaunchedEffect(state, hasRoom, isFree) {
        if (page.isIn && isFree) {
            view.untilStill()
            slot.row.show(if (state == null) hasRoom else state != TrackState.Nothing, view::moveHeader)
        }
    }
    val said = state?.let { saidOf(it, page) }
    val isUnder = said != null && (state is TrackState.Tracked || !fitsBeside(said, slot.width))
    LaunchedEffect(isUnder, isFree) {
        if (!isFree) return@LaunchedEffect
        view.untilStill()
        slot.line.show(isUnder, view::moveHeader)
    }
    if (!slot.row.isListed && page.popup == null) return

    val margin = appLook.margin
    val context = LocalContext.current.applicationContext
    val popup = page.popup
    Layout(
        contents = listOf(
            {
                val isCovered = popup != null && page.isOpen
                val covered = if (isCovered) Modifier.clearAndSetSemantics {} else Modifier
                // Gone before the popup's ground reaches its foot
                Column(covered.graphicsLayer { alpha = if (popup == null) 1f else 1 - slot.share(page) }) {
                    if (slot.row.isListed) {
                        Box(slot.row.modifier().padding(top = ROW_TOP).heightIn(min = ROW).fillMaxWidth()) {
                            TrackRow(story, state, said.takeUnless { isUnder })
                        }
                    }
                    if (slot.line.isListed) {
                        Box(
                            view.across.under(slot.row.part)
                                .then(slot.line.modifier())
                                .padding(horizontal = margin, vertical = 4.dp)
                                .heightIn(min = LINE)
                                .fillMaxWidth(),
                        ) {
                            SaidWords(said.takeIf { isUnder }, story, maxLines = 4)
                        }
                    }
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
                        actions = popupActions(story, popup, context),
                        modifier = Modifier.uncovered(0.dp) { slot.share(page) },
                    )
                }
            },
        ),
        modifier = Modifier.fillMaxWidth().onPlaced { slot.at = it },
    ) { (rows, popups), constraints ->
        val wide = Constraints(maxWidth = constraints.maxWidth)
        val row = rows.first().measure(wide)
        val panel = popups.firstOrNull()?.measure(wide)
        slot.width = constraints.maxWidth
        slot.closed = row.height
        slot.open = if (panel == null) 0 else (POPUP_TOP + POPUP_AFTER).roundToPx() + panel.height
        layout(constraints.maxWidth, maxOf(slot.closed, slot.open)) {
            row.placeRelative(0, 0)
            panel?.placeRelative(0, POPUP_TOP.roundToPx())
        }
    }
}

private fun popupActions(story: Story, popup: TrackPopup, context: Context) = PopupActions(
    onNo = story.tracking::openList,
    onTrack = { isPrivate ->
        if (popup is TrackPopup.Same) story.tracking.tracking.track(popup.match, isPrivate, context::sayNotPrivate)
        story.shutPopup()
    },
    onStatus = {
        story.tracking.tracking.setStatus(it, context::sayLeft, context::sayRefused)
        story.shutPopup()
    },
    onScore = {
        story.tracking.tracking.setScore(it, context::sayLeft, context::sayRefused)
        story.shutPopup()
    },
)

private fun Context.sayNotPrivate(names: List<String>) = sayLeft(MR.strings.neiro_tracking_not_private, names)

private fun Context.sayLeft(what: StringResource, names: List<String>) {
    val _ = toast(stringResource(what, names.joinToString()), Toast.LENGTH_LONG)
}

private fun Context.sayRefused(name: String, said: String) {
    val _ = toast("$name: $said", Toast.LENGTH_LONG)
}

private fun Story.openPopup(popup: TrackPopup, isUnasked: Boolean = false) {
    if (tracking.popup != null) return
    tracking.open(popup, isUnasked)
    view.track?.move(tracking, view::moveHeader)
}

private fun Story.shutPopup() {
    if (!tracking.isOpen) return
    tracking.shut()
    foldPopup()
}

private fun Story.foldPopup() = view.track?.move(tracking, view::moveHeader) ?: tracking.gone()

private fun Story.closeList() {
    val hasPopup = tracking.isOpen
    tracking.closeList()
    if (hasPopup) foldPopup()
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
            var touched = view.touches.count
            page.state.collectLatest { state ->
                if (state is TrackState.Tracked || state == TrackState.Nothing) {
                    touched = view.touches.count
                    if (page.popup is TrackPopup.Same) shown.shutPopup()
                }
                val match = (state as? TrackState.Untracked)?.lookup as? Lookup.One ?: return@collectLatest
                if (!match.opens) return@collectLatest
                // The dialog it was added from may still be closing
                val _ = withTimeoutOrNull(CLOSING) { snapshotFlow { window.isWindowFocused }.first { it } }
                val isAlone = window.isWindowFocused && !shown.state.isAnySelected && page.matches == null
                val isUntouched = view.touches.isUntouched(touched, view.scrolled())
                if (!isAlone || !isUntouched) return@collectLatest
                launch {
                    view.touches.moves {
                        shown.openPopup(TrackPopup.Same(match.match, match.trackerIds), isUnasked = true)
                        val _ = snapshotFlow { view.across.isMoving }.first { !it }
                    }
                }
            }
        }
    }
    BackHandler(enabled = page.isOpen && !page.isUnasked) { story.shutPopup() }
    page.matches?.let { list ->
        MatchSheet(
            list = list,
            manga = story.manga,
            nameOf = page::nameOf,
            trackersOf = page::trackersOf,
            onPick = { match, isPrivate ->
                page.tracking.track(match, isPrivate, context::sayNotPrivate)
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

/** What MangaBaka does or did for a series; [opens]: a tap does what Track does. */
private class Said(val words: String, val isWorking: Boolean = false, val opens: Boolean = false)

@Composable
private fun saidOf(state: TrackState, page: PageTracking): Said? {
    val adding = when (state) {
        TrackState.Nothing -> return null
        is TrackState.Tracked -> state.adding
        is TrackState.Untracked -> {
            val lookup = state.lookup
            when (lookup) {
                Lookup.None -> state.adding
                Lookup.Searching ->
                    return Said(stringResource(MR.strings.neiro_tracking_searching), isWorking = true)
                is Lookup.One -> return Said(stringResource(MR.strings.neiro_tracking_match), opens = true)
                is Lookup.Several ->
                    return Said(stringResource(MR.strings.neiro_tracking_matches, lookup.count), opens = true)
                Lookup.NoMatch -> return Said(stringResource(MR.strings.neiro_tracking_no_match))
                Lookup.NoAnswer -> return Said(stringResource(MR.strings.neiro_tracking_silent))
            }
        }
    } ?: return null
    val (words, on) = when {
        adding.isSearching -> MR.strings.neiro_tracking_searching_for to adding.trackerIds
        adding.added.isNotEmpty() -> MR.strings.neiro_tracking_added to adding.added
        else -> MR.strings.neiro_tracking_no_match_for to adding.notFound
    }
    val names = page.namesOf(on)
    return if (names.isEmpty()) null else Said(stringResource(words, allOf(names)), adding.isSearching)
}

/** Whether what is [said] has room beside Track, [width] pixels being there, without making the row higher. */
@Composable
private fun fitsBeside(said: Said, width: Int): Boolean {
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val style = MaterialTheme.typography
    val track = stringResource(MR.strings.action_track)
    val sides = appLook.margin * 2
    return with(LocalDensity.current) {
        val button = measurer.measure(track, style.titleMedium, maxLines = 1).size.width + BUTTON_SIDES.roundToPx()
        val room = width - button - (sides + BESIDE + FACE + FACE_GAP).roundToPx()
        room > 0 &&
            with(measurer.measure(said.words + OPENS, style.bodyMedium, constraints = Constraints(maxWidth = room))) {
                size.height <= ROW.roundToPx() && lineCount <= 2 && !hasVisualOverflow
            }
    }
}

/** Track with what is [said] beside it, or the trackers and how it stands there. */
@Composable
private fun TrackRow(story: Story, state: TrackState?, said: Said?) {
    updateTransition(state, label = "tracking").Crossfade(
        animationSpec = lookMotion.swap,
        contentKey = { it?.javaClass },
    ) { shown ->
        when (shown) {
            null, TrackState.Nothing -> Spacer(Modifier.fillMaxWidth().height(ROW))
            is TrackState.Tracked -> TrackedRow(story, shown)
            is TrackState.Untracked -> Row(
                Modifier.fillMaxWidth().heightIn(min = ROW).padding(end = appLook.margin),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val on = shown.byIds.mapNotNull(story.tracking::tracker)
                HoldToTrack(on, onTrack = { story.tracking.tracking.track(isPrivate = true) }) { hold ->
                    appLook.quietButton(stringResource(MR.strings.action_track), hold) { story.track(shown) }
                }
                Box(Modifier.weight(1f).padding(start = BESIDE), contentAlignment = Alignment.CenterEnd) {
                    SaidWords(said, story, maxLines = 2)
                }
            }
        }
    }
}

/** One takes the place of the other; TalkBack hears each once. */
@Composable
private fun SaidWords(said: Said?, story: Story, maxLines: Int) {
    val open = {
        val _ = (story.tracking.state.value as? TrackState.Untracked)?.let(story::track)
    }
    Box(
        // Apart from the header it is in
        Modifier.semantics(mergeDescendants = true) {
            if (said == null) return@semantics
            contentDescription = said.words
            liveRegion = LiveRegionMode.Polite
            if (!said.opens) return@semantics
            role = Role.Button
            onClick {
                open()
                true
            }
        },
    ) {
        Crossfade(said, Modifier.clearAndSetSemantics {}, lookMotion.swap, label = "said") { shown ->
            if (shown == null) return@Crossfade
            val touch = if (shown.opens) {
                Modifier.clickable(onClick = open).heightIn(min = 48.dp)
            } else {
                Modifier
            }
            BakaWords(shown.words + if (shown.opens) OPENS else "", touch, shown.isWorking, maxLines)
        }
    }
}

/** MangaBaka's picture and [words] with its name, which a line runs under while it [works][isWorking]. */
@Composable
internal fun BakaWords(
    words: String,
    modifier: Modifier = Modifier,
    isWorking: Boolean = false,
    maxLines: Int = 2,
) = Row(
    modifier,
    verticalAlignment = Alignment.CenterVertically,
) {
    MangaBakaFace(FACE)
    WorkingWords(words, isWorking, Modifier.padding(start = FACE_GAP), maxLines)
}

@Composable
internal fun WorkingWords(words: String, isWorking: Boolean, modifier: Modifier = Modifier, maxLines: Int = 2) =
    Box(modifier) {
        Text(
            text = words,
            color = lookColors.ink,
            style = appLook.fitted(MaterialTheme.typography.bodyMedium, words),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (isWorking) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
                WorkLine(Modifier.offset(y = 6.dp).fillMaxWidth())
            }
        }
    }

/** The trackers it is on, how it stands there, and Undo until the page is left, then the score and what else there is. */
@Composable
private fun TrackedRow(story: Story, state: TrackState.Tracked) {
    val page = story.tracking
    val ids = state.on.map { it.trackerId }
    val trackers = ids.mapNotNull(page::tracker)
    val names = trackers.map { it.name }
    val label = state.status?.label ?: state.furthest.status
        ?: if (story.work.place > 0 || story.work.last?.let { it > 0 } == true) {
            MR.strings.reading
        } else {
            MR.strings.plan_to_read
        }
    val status = stringResource(label)
    val said = (listOf(stringResource(MR.strings.manga_tracking_tab)) + names + status).joinToString()
    val score = stringResource(MR.strings.score)
    val each = story.actions.onTracking
    TrackedParts(
        logos = { trackers.forEach { TrackerLogo(it, LOGO, Modifier.clearAndSetSemantics {}) } },
        status = {
            Word(
                "$status ›",
                onClick = { page.askStatus(opens = { story.openPopup(it) }, orElse = each) },
                Modifier.semantics {
                    contentDescription = said
                    liveRegion = LiveRegionMode.Polite
                },
            )
        },
        score = {
            if (state.canUndo || !page.hasScore(ids)) return@TrackedParts
            val points = state.points
            Word(
                if (points == null) "$score ›" else "★ ${"$points".localDigits()} ›",
                onClick = { story.openPopup(TrackPopup.Score) },
                Modifier.semantics { contentDescription = if (points == null) score else "$score $points" },
            )
        },
        end = {
            if (state.canUndo) {
                Word(
                    stringResource(MR.strings.neiro_action_undo),
                    onClick = page.tracking::undo,
                    Modifier.offset(x = 12.dp),
                    color = lookColors.accent,
                )
            } else {
                HomeMenuBox(menuOf(page, ids, each), Modifier.offset(x = 14.dp)) { open ->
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
        modifier = Modifier.fillMaxWidth().height(ROW).padding(horizontal = appLook.margin),
    )
}

private fun menuOf(page: PageTracking, on: List<Long>, each: () -> Unit) = listOfNotNull(
    HomeMenuItem(MR.strings.neiro_tracking_change, MaterialSymbols.Rounded.Search, page::openList)
        .takeIf { page.isPicked(on) },
    HomeMenuItem(MR.strings.neiro_tracking_each, MaterialSymbols.Rounded.FormatListNumbered, each),
    HomeMenuItem(MR.strings.neiro_tracking_stop, MaterialSymbols.Rounded.PlaylistRemove) { page.isStopping = true }
        .takeIf { page.isPicked(on) },
)

/** All on one line: the logos lie over each other as far as the words need the room, then the status is cut short. */
@Composable
private fun TrackedParts(
    logos: @Composable () -> Unit,
    status: @Composable () -> Unit,
    score: @Composable () -> Unit,
    end: @Composable () -> Unit,
    modifier: Modifier,
) = Layout(contents = listOf(logos, status, score, end), modifier) {
        (logoBoxes, statusBox, scoreBox, endBox),
        constraints,
    ->
    val width = constraints.maxWidth
    val free = Constraints(maxWidth = width)
    val images = logoBoxes.map { it.measure(Constraints()) }
    val wide = images.firstOrNull()?.width ?: 0
    val gaps = images.size - 1
    val last = endBox.first().measure(free)
    val points = scoreBox.firstOrNull()?.measure(free)
    val least = wide + gaps * LEAST_STEP.roundToPx()
    val rest = width - last.width - (points?.width ?: 0)
    val name = statusBox.first().measure(Constraints(maxWidth = (rest - least).coerceAtLeast(0)))
    val step = if (gaps > 0) minOf(wide + 6.dp.roundToPx(), (rest - name.width - wide).coerceAtLeast(0) / gaps) else 0
    layout(width, constraints.minHeight) {
        fun middle(height: Int) = (constraints.minHeight - height) / 2
        images.forEachIndexed { at, image -> image.placeRelative(at * step, middle(image.height)) }
        var x = wide + gaps.coerceAtLeast(0) * step
        name.placeRelative(x, middle(name.height))
        x += name.width
        points?.placeRelative(x, middle(points.height))
        last.placeRelative(width - last.width, middle(last.height))
    }
}

private const val OPENS = " ›"
private const val STILL_FRAMES = 3
private val ROW_TOP = 12.dp
private val ROW = 48.dp
private val LINE = 28.dp
private val LOGO = 28.dp

/** How much of a logo is in sight under the next one at least. */
private val LEAST_STEP = 10.dp

private val FACE = 20.dp
private val FACE_GAP = 8.dp
private val BESIDE = 20.dp

/** Of the widest look's Track. */
private val BUTTON_SIDES = 64.dp

/** Where the popup starts under the cover, and what is after it. */
private val POPUP_TOP = 14.dp
private val POPUP_AFTER = 4.dp
private val CLOSING = 500.milliseconds
