package neiro.track

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.delay
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Block
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.Sync
import neiro.home.HomeMenu
import neiro.home.HomeMenuItem
import neiro.home.movingCoverColors
import neiro.look.LocalCoversFly
import neiro.look.MainButton
import neiro.look.TraySpots
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.story.Quiet
import neiro.story.Word
import neiro.tray.TRAY_BUTTON
import neiro.tray.TRAY_PAD
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.seconds

/** What can be done from a tray that asks about tracking. */
class AskActions(
    val onTrack: () -> Unit,
    val onSkip: () -> Unit,
    /** Sets how series are tracked from now on. */
    val onChoose: (StartTracking) -> Unit,
    /** Half of it was in sight for a second. */
    val onSeen: () -> Unit,
)

/**
 * Whether the series of [offer] is to be tracked, under its cover, whose middle is at [cover], in pixels from the start:
 * what was found, on which trackers, and the two answers. [tracker] gives the tracker with an id.
 */
@Composable
internal fun AskPanel(
    offer: AskOffer,
    tracker: (Long) -> Tracker?,
    cover: Density.() -> Float,
    actions: AskActions,
    modifier: Modifier = Modifier,
) {
    val look = appLook
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var buttonAt by remember { mutableFloatStateOf(0f) }
    var isInSight by remember { mutableStateOf(false) }
    LaunchedEffect(offer, isInSight) {
        if (!isInSight) return@LaunchedEffect
        delay(1.seconds)
        actions.onSeen()
    }
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .then(look.trayEdge { TraySpots(cover(), buttonAt.takeIf { it > 0f }) })
            .onPlaced { root = it }
            .onGloballyPositioned { isInSight = it.boundsInWindow().height >= it.size.height / 2f }
            // What it lies on isn't pressed through it
            .pointerInput(Unit) { detectTapGestures {} }
            .padding(horizontal = look.margin, vertical = TRAY_PAD),
    ) {
        val room = maxWidth
        val isWide = room + look.margin * 2 >= WIDE
        val side: @Composable (Dp) -> Unit = { width ->
            Trackers(offer, tracker, width)
            Buttons(
                offer,
                actions,
                Modifier.onPlaced {
                    val at = root?.takeIf(LayoutCoordinates::isAttached)?.localPositionOf(it) ?: return@onPlaced
                    buttonAt = at.y + it.size.height / 2f
                },
            )
        }
        if (isWide) {
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                FoundEntry(offer, actions, Modifier.weight(1f))
                Column(Modifier.width(SIDE)) { side(SIDE) }
            }
        } else {
            Column {
                FoundEntry(offer, actions)
                Spacer(Modifier.height(10.dp))
                side(room)
            }
        }
    }
}

/** The entry: what it looks like and is called, so it can be told whether it is the series. */
@Composable
private fun FoundEntry(offer: AskOffer, actions: AskActions, modifier: Modifier = Modifier) {
    val found = offer.found
    val name = found.title.ifEmpty { offer.manga.title }
    val question = stringResource(MR.strings.neiro_tracking_question, name)
    val pane = stringResource(MR.strings.manga_tracking_tab)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(TRAY_PAD)) {
        EntryCover(found.cover, name)
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            Column(
                Modifier.semantics(mergeDescendants = true) {
                    paneTitle = pane
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = question
                    heading()
                },
            ) {
                Text(
                    text = name,
                    style = appLook.fitted(MaterialTheme.typography.titleLarge, name),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val under = offer.ownName ?: found.people.map { it.localDigits() }.dotted()
                if (under.isNotEmpty()) Quiet(under, maxLines = 2)
            }
            Word(
                text = stringResource(MR.strings.action_search) + " ›",
                onClick = { offer.search() },
                modifier = Modifier.offset(x = (-12).dp),
                color = lookColors.accent,
            )
        }
        Box(Modifier.offset(x = 14.dp, y = (-10).dp)) { Dots(actions) }
    }
}

@Composable
private fun EntryCover(url: String, name: String) {
    val modifier = Modifier.width(64.dp).clearAndSetSemantics {}
    if (url.isEmpty()) {
        val shape = lookCoverShape(MaterialTheme.shapes.small)
        Spacer(modifier.height(96.dp).background(lookColors.ink.copy(alpha = 0.12f), shape))
        return
    }
    CompositionLocalProvider(LocalCoversFly provides false) {
        // Of no series of the app: only its address counts
        val cover = MangaCover(mangaId = -1, sourceId = -1, isMangaFavorite = false, url = url, lastModified = null)
        appLook.cover(cover, name, modifier)
    }
}

@Composable
private fun Dots(actions: AskActions) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isOpen = true }) {
            Icon(
                imageVector = MaterialSymbols.Rounded.MoreVert,
                contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                tint = lookColors.mid,
            )
        }
        val items = listOf(
            HomeMenuItem(MR.strings.neiro_tracking_always, MaterialSymbols.Rounded.Sync) {
                actions.onTrack()
                actions.onChoose(StartTracking.AUTOMATIC)
            },
            HomeMenuItem(MR.strings.neiro_tracking_never, MaterialSymbols.Rounded.Block) {
                actions.onChoose(StartTracking.OFF)
            },
        )
        HomeMenu(items, isOpen) { isOpen = false }
    }
}

/** The trackers in a room [width] wide, each selected or not; one without an entry is searched. */
@Composable
private fun Trackers(offer: AskOffer, tracker: (Long) -> Tracker?, width: Dp) {
    val all = offer.found.trackers.mapNotNull { on -> tracker(on.trackerId)?.let { it to on } }
    val cells = all.map { (tracker, on) ->
        val state = stateOf(tracker, on, offer.place)
        val isSelected = offer.isSelected(on)
        val said = "${tracker.name}, $state"
        val touch = when {
            !on.isThere -> Modifier.clickable(
                onClickLabel = stringResource(MR.strings.action_search),
                role = Role.Button,
            ) { offer.search(on.trackerId) }.semantics { contentDescription = said }
            all.size == 1 -> Modifier
            else -> Modifier.toggleable(isSelected, role = Role.Checkbox) { offer.toggle(on.trackerId) }
                .semantics { contentDescription = said }
        }
        TrackerCell(
            tracker = tracker,
            state = state,
            color = if (on.isThere) lookColors.ink else lookColors.mid,
            isFaint = !on.isThere,
            mark = isSelected.takeIf { on.isThere && all.size > 1 },
            touch = touch,
        )
    }
    TrackerCells(cells, width, Modifier.padding(bottom = 12.dp), gap = 8.dp)
}

/** "Ch. 14", never on two lines. */
@Composable
internal fun chapterText(place: Double): String =
    stringResource(MR.strings.neiro_tracking_chapter, formatChapterNumber(place)).replace(' ', '\u00A0')

@Composable
private fun Buttons(offer: AskOffer, actions: AskActions, modifier: Modifier) {
    val isAny = offer.selected.isNotEmpty()
    val button = trackButton(offer.manga, isAny, actions.onTrack)
    Box(Modifier.heightIn(min = TRAY_BUTTON)) {
        appLook.trayButtons(
            no = stringResource(MR.strings.neiro_tracking_skip),
            onNo = actions.onSkip,
            button = button,
            modifier = modifier.isUsable(isAny),
        )
    }
}

/** Track, in the color of [manga]; without anything selected it does nothing ([isUsable]). */
@Composable
internal fun trackButton(manga: Manga, isAny: Boolean, onTrack: () -> Unit): MainButton {
    val colors = movingCoverColors(manga.asMangaCover())
    val label = stringResource(MR.strings.action_track)
    return MainButton(
        label = label,
        number = null,
        together = label,
        container = colors.container,
        content = colors.content,
        onClick = { if (isAny) onTrack() },
    )
}

internal fun Modifier.isUsable(isAny: Boolean): Modifier =
    if (isAny) this else alpha(0.5f).semantics { disabled() }

/** From here on what was found and the trackers are beside each other. */
private val WIDE = 600.dp
private val SIDE = 400.dp
