package neiro.track

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import neiro.look.LookEasing
import neiro.look.SeriesOpening
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.story.HEADER_COVER
import neiro.story.Quiet
import neiro.story.Story
import neiro.story.StoryTrack
import neiro.tray.opening
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/** What stands right under the cover: the trackers a series is on, what was found for it, or the tray that asks. */
@Composable
internal fun UnderCover(story: Story) {
    val tracking = story.tracking
    val tray = tracking.tray
    val row = trackLine(story)
    // One that comes while the page is there makes its room
    val rowShare = remember { Animatable(if (row == null) 0f else 1f) }
    LaunchedEffect(row != null) {
        val _ = if (row == null) rowShare.snapTo(0f) else rowShare.animateTo(1f, tween(ROW_MS, easing = LookEasing))
    }
    if (row == null && tray == null) return
    val scope = rememberCoroutineScope()
    val margin = appLook.margin
    val middle: Density.() -> Float = { (margin + HEADER_COVER / 2).toPx() }
    val density = LocalDensity.current
    fun trayHeight(height: Int) = with(density) {
        story.view.trayRoom = height + TRAY_AFTER.roundToPx()
        story.view.trayEnd = height + (TRAY_TOP * 2).roundToPx()
    }
    Layout(
        contents = listOf(
            {
                if (row != null) {
                    TrackLineRow(
                        row,
                        onClick = {
                            when {
                                row.stands != null -> story.actions.onTracking()
                                tracking.offer != null -> scope.launch { tracking.open { story.openTray() } }
                                else -> tracking.search()
                            }
                        },
                        Modifier.graphicsLayer { alpha = (1f - tracking.share) * rowShare.value },
                    )
                }
            },
            {
                if (tray != null) {
                    AskPanel(
                        offer = tray,
                        tracker = tracking.ask::tracker,
                        cover = middle,
                        actions = AskActions(
                            onTrack = tracking::track,
                            onSkip = tracking::skip,
                            onChoose = tracking.ask::choose,
                            onSeen = { tracking.ask.seen(tray.manga, tray.by, Clock.System.now()) },
                        ),
                        modifier = Modifier.opening(null, 0.dp, { trayHeight(it) }) { tracking.share },
                    )
                }
            },
        ),
        modifier = Modifier.fillMaxWidth().onPlaced { story.view.underCover = it },
    ) { (rows, trays), constraints ->
        val wide = constraints.copy(minHeight = 0)
        val line = rows.firstOrNull()?.measure(wide)
        val panel = trays.firstOrNull()?.measure(wide)
        val share = tracking.share
        val closed = if (line == null) 0f else line.height * (1f - share) * rowShare.value
        val open = if (panel == null) 0f else panel.height + TRAY_AFTER.toPx() * share
        layout(constraints.maxWidth, (closed + open).roundToInt()) {
            line?.placeRelative(0, ROW_TOP.roundToPx())
            panel?.placeRelative(0, TRAY_TOP.roundToPx())
        }
    }
}

/** Opens the tray, the page going up as far as it wouldn't fit over the foot. */
private suspend fun Story.openTray() = view.touches.moves {
    // Until it is laid out
    repeat(2) { withFrameNanos {} }
    val slot = view.underCover?.takeIf { it.isAttached }
    if (slot == null || slot.positionInRoot().y <= view.barHeight) {
        // Up there, without moving what is in sight
        val before = slot?.size?.height ?: 0
        tracking.jump()
        if (slot != null) view.scroll((view.trayRoom - before).toFloat())
        return@moves
    }
    val foot = slot.findRootCoordinates().size.height - view.footHeight
    var isFollowing = true
    tracking.move {
        if (view.isScrolling) isFollowing = false
        if (!isFollowing || !slot.isAttached) return@move
        val end = slot.positionInRoot().y + view.trayEnd * tracking.share
        if (end > foot) view.scroll(end - foot)
    }
}

/** Has the page ask about its series when it is time to, and shuts the tray again. Stops as the page is left. */
@Composable
internal fun AskOnPage(story: Story) {
    val tracking = story.tracking
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val window = LocalWindowInfo.current
    val isSelecting by rememberUpdatedState(story.state.isAnySelected)
    val shown by rememberUpdatedState(story)
    LaunchedEffect(tracking, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            suspend fun isFree(): Boolean {
                // The dialog it was added from may still be closing
                val _ = withTimeoutOrNull(CLOSING) { snapshotFlow { window.isWindowFocused }.first { it } }
                return window.isWindowFocused && !isSelecting && !story.view.touches.isDown
            }
            launch { tracking.followAdded(::isFree) { shown.openTray() } }
            val _ = snapshotFlow { SeriesOpening.move?.isMoving == true }.first { !it }
            tracking.opened(::isFree) { shown.openTray() }
        }
    }
    LaunchedEffect(tracking.isOpen) {
        if (!tracking.isOpen && tracking.tray != null) story.view.touches.moves { tracking.move() }
    }
    BackHandler(enabled = tracking.isOpen && tracking.tray?.by == AskedBy.HAND) { tracking.close() }
    tracking.tray?.let { AskSearch(it, onTracked = tracking::answered) }
    tracking.search?.let {
        EntrySearchSheet(story.manga.id, it, onTracked = tracking::answered, onDismissRequest = tracking::endSearch)
    }
}

/**
 * What the row under the cover says of the [trackers]: where the series [stands] on one, or that it can be tracked there.
 * Without any it is only a way to the search.
 */
private class TrackLine(
    val trackers: List<Tracker>,
    val stands: StoryTrack? = null,
    /** How far the series is read here, by any count: up to the first chapter left out, or the last one read. */
    val places: Set<Double> = emptySet(),
)

@Composable
private fun trackLine(story: Story): TrackLine? {
    val tracks = story.model.tracks.mapNotNull { track ->
        story.tracking.ask.tracker(track.trackerId)?.let { it to track }
    }
    val offer = story.tracking.offer
    // Those link by themselves
    val own = tracks.filter { it.first !is EnhancedTracker }
    if (own.isEmpty() && offer != null) {
        val found = offer.found.trackers.filter { it.isThere }.mapNotNull { story.tracking.ask.tracker(it.trackerId) }
        return TrackLine(found)
    }
    val shown = own.ifEmpty { tracks }
    val chapters = story.state.chapters
    val mine = remember(chapters) { ListEntry.placeOf(chapters.map { it.chapter }) }
    val last = remember(chapters) { chapters.maxOfOrNull { if (it.chapter.read) it.chapter.chapterNumber else 0.0 } }
    val stands = furthest(shown.map { it.second }, mine)
        ?: return TrackLine(emptyList()).takeIf { story.tracking.isTrackable }
    return TrackLine(shown.map { it.first }, stands, setOfNotNull(mine, last))
}

/** The one of [tracks] the series is furthest on, then one with a score; [mine] is how far it is read here. */
internal fun furthest(tracks: List<StoryTrack>, mine: Double): StoryTrack? =
    tracks.maxWithOrNull(compareBy({ it.place ?: mine }, { it.score != null }, { -tracks.indexOf(it) }))

@Composable
private fun TrackLineRow(line: TrackLine, onClick: () -> Unit, modifier: Modifier) {
    val look = appLook
    val words = line.stands?.let { wordsOf(line, it) }
    val text = (words?.map { it.first }?.dotted() ?: stringResource(MR.strings.action_track)) + " ›"
    val names = line.trackers.map { it.name }
    val isQuiet = line.trackers.isEmpty()
    val said = if (isQuiet) {
        listOf(stringResource(MR.strings.action_track))
    } else {
        listOf(stringResource(MR.strings.manga_tracking_tab)) + names + words.orEmpty().map { it.second }
    }
    Row(
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = said.joinToString() }
            .height(ROW)
            .padding(horizontal = look.margin),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        line.trackers.forEach { TrackerLogo(it, 28.dp, Modifier.clearAndSetSemantics {}) }
        if (isQuiet) {
            Quiet(text)
            return@Row
        }
        Spacer(Modifier.width(4.dp))
        val isOffer = line.stands == null
        Text(
            text = text,
            color = if (isOffer) lookColors.accent else lookColors.ink,
            style = with(MaterialTheme.typography) { if (isOffer) labelLarge else look.fitted(bodyMedium, text) },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Where a series [stands] on a tracker, each as it is written and as it is said: "Reading", "Ch. 8", "★ 8.5". */
@Composable
private fun wordsOf(line: TrackLine, stands: StoryTrack): List<Pair<String, String>> {
    val isStarted = line.places.any { it > 0 }
    val status = stands.status ?: if (isStarted) MR.strings.reading else MR.strings.plan_to_read
    val name = stringResource(status)
    val place = stands.place?.takeIf { it > 0 && it !in line.places }?.let {
        chapterText(it) to stringResource(MR.strings.display_mode_chapter, formatChapterNumber(it))
    }
    val score = stands.score?.let {
        val isNumber = it.replace(',', '.').toDoubleOrNull() != null
        (if (isNumber) "★ ${it.localDigits()}" else it) to "${stringResource(MR.strings.score)} $it"
    }
    return listOfNotNull(name to name, place, score)
}

private val ROW = 48.dp

/** As long as the heart takes to change. */
private const val ROW_MS = 240
private val ROW_TOP = 6.dp

/** Before the tray and after it, where the header goes on 12 after what stands here. */
private val TRAY_TOP = 8.dp
private val TRAY_AFTER = 4.dp
private val CLOSING = 500.milliseconds
