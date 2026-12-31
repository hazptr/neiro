package neiro.track

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.capitalize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.toLowerCase
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.util.system.toast
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.MoreVert
import neiro.home.HomeMenuBox
import neiro.home.HomeMenuItem
import neiro.home.movingCoverColors
import neiro.look.AlertDialog
import neiro.look.LocalCoversFly
import neiro.look.MainButton
import neiro.look.TraySpots
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookMotion
import neiro.story.Quiet
import neiro.tray.TRAY_PAD
import neiro.tray.WorkLine
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.stringResource

/** What a tap in a [TrackPopup] does. */
internal class PopupActions(
    val onSearch: () -> Unit,
    val onTrack: (isPrivate: Boolean) -> Unit,
    val onStatus: (ListStatus) -> Unit,
    /** Of 10, 0 for none. */
    val onScore: (Int) -> Unit,
    /** Never on these trackers by itself. */
    val onSkip: () -> Unit,
    /** Changes nothing. */
    val onClose: () -> Unit,
    /** What one that came by itself has in its menu. */
    val more: List<HomeMenuItem> = emptyList(),
)

/**
 * The [popup] under the cover of [manga], whose middle is at [cover], in pixels from the start: a question, or what there
 * is to pick from. It is open by [share]; [tracker] has a tracker's id.
 */
@Composable
internal fun TrackPopupPanel(
    popup: TrackPopup,
    state: TrackState?,
    manga: Manga,
    tracker: (Long) -> Tracker?,
    cover: Density.() -> Float,
    share: () -> Float,
    actions: PopupActions,
    modifier: Modifier = Modifier,
) {
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var buttonAt by remember { mutableFloatStateOf(0f) }
    val title = stringResource(
        when (popup) {
            is TrackPopup.Question -> MR.strings.manga_tracking_tab
            is TrackPopup.Status -> MR.strings.track_status
            TrackPopup.Score -> MR.strings.score
        },
    )
    val hasButton = popup is TrackPopup.Question
    val edge = appLook.trayEdge {
        TraySpots(cover(), buttonAt.takeIf { hasButton && it > 0f }, share(), isRound = !hasButton)
    }
    Box(
        modifier
            .fillMaxWidth()
            .then(edge)
            .onPlaced { root = it }
            // What it lies on isn't pressed through it
            .pointerInput(Unit) { detectTapGestures {} }
            // Apart from the header it is in: it is read as one
            .semantics(mergeDescendants = true) {
                paneTitle = title
                isTraversalGroup = true
                heading()
                dismiss {
                    actions.onClose()
                    true
                }
            },
    ) {
        val tracked = state as? TrackState.Tracked
        val onButton = { button: LayoutCoordinates ->
            val at = root?.takeIf(LayoutCoordinates::isAttached)?.localPositionOf(button)
            if (at != null) buttonAt = at.y + button.size.height / 2f
        }
        when (popup) {
            is TrackPopup.Named -> Named(popup, manga, tracker, actions, onButton)
            is TrackPopup.Same -> Same(popup, manga, popup.trackerIds.mapNotNull(tracker), actions, onButton)
            is TrackPopup.Status -> Statuses(title, popup.all, tracked?.status, actions)
            TrackPopup.Score -> Scores(title, tracked?.points, actions)
        }
    }
}

@Composable
private fun PopupTitle(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) = Text(
    text = text,
    modifier = modifier,
    color = lookColors.ink,
    style = appLook.fitted(MaterialTheme.typography.titleMedium, text),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)

/** The first row of a popup to pick from: all of it closes that. */
@Composable
private fun TitleRow(title: String, onClose: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .clickable(role = Role.Button, onClick = onClose)
        .heightIn(min = 48.dp)
        .padding(horizontal = appLook.margin),
    verticalAlignment = Alignment.CenterVertically,
) {
    PopupTitle(title, Modifier.weight(1f))
    Icon(
        MaterialSymbols.Rounded.KeyboardArrowUp,
        contentDescription = stringResource(MR.strings.neiro_sheet_collapse),
        tint = lookColors.mid,
        modifier = Modifier.size(20.dp),
    )
}

/** An entry that may be the series, shown so that this can be told, and the [trackers] it would go to. */
@Composable
private fun Same(
    popup: TrackPopup.Same,
    manga: Manga,
    trackers: List<Tracker>,
    actions: PopupActions,
    onButton: (LayoutCoordinates) -> Unit,
) = Column(Modifier.padding(horizontal = appLook.margin, vertical = TRAY_PAD)) {
    val match = popup.match
    Row(horizontalArrangement = Arrangement.spacedBy(TRAY_PAD)) {
        // The logos stand level with the cover's foot
        Column(Modifier.weight(1f).heightIn(min = 132.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                PopupTitle(match.title, maxLines = 2)
                val facts = factsOf(match)
                if (facts.isNotEmpty()) Quiet(facts, Modifier.padding(top = 2.dp))
                LogoWords(
                    stringResource(MR.strings.neiro_tracking_via, MANGABAKA),
                    Modifier.padding(top = 10.dp),
                )
            }
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.Bottom) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) { trackers.forEach { TrackerLogo(it, LOGO) } }
                More(actions.more)
            }
        }
        EntryCover(match, 88.dp)
    }
    Spacer(Modifier.height(TRAY_PAD))
    TrackButtons(stringResource(MR.strings.action_search), actions.onSearch, trackers, manga, actions, onButton)
}

/** The trackers its ids lead to, by name, and those MangaBaka is still asked for. */
@Composable
private fun Named(
    popup: TrackPopup.Named,
    manga: Manga,
    tracker: (Long) -> Tracker?,
    actions: PopupActions,
    onButton: (LayoutCoordinates) -> Unit,
) = Column(Modifier.padding(horizontal = appLook.margin, vertical = TRAY_PAD)) {
    val motion = lookMotion
    Row(Modifier.padding(vertical = 2.dp)) {
        AnimatedContent(
            targetState = popup,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                fadeIn(motion.swap) togetherWith fadeOut(motion.swap) using
                    SizeTransform(clip = false) { _, _ -> motion.slide() }
            },
            label = "trackers",
        ) { shown ->
            Names {
                shown.trackerIds.mapNotNull(tracker).forEach { AskedTracker(it) }
                val looking = shown.looking.mapNotNull(tracker)
                if (looking.isNotEmpty()) LookingFor(looking)
            }
        }
        More(actions.more)
    }
    Spacer(Modifier.height(TRAY_PAD))
    TrackButtons(
        no = stringResource(MR.strings.neiro_tracking_skip),
        onNo = actions.onSkip,
        trackers = popup.all.mapNotNull(tracker),
        manga = manga,
        actions = actions,
        onButton = onButton,
    )
}

@Composable
private fun Names(content: @Composable () -> Unit) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(18.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) { content() }

@Composable
private fun AskedTracker(tracker: Tracker, isDimmed: Boolean = false) =
    Row(Modifier.heightIn(min = LOGO), verticalAlignment = Alignment.CenterVertically) {
        TrackerLogo(tracker, LOGO, Modifier.clearAndSetSemantics {}.alpha(if (isDimmed) DIMMED else 1f))
        Text(
            text = tracker.name,
            modifier = Modifier.padding(start = 8.dp),
            color = if (isDimmed) lookColors.mid else lookColors.ink,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

/** [trackers] that MangaBaka is asked for, with the line that runs under them. */
@Composable
private fun LookingFor(trackers: List<Tracker>) {
    val searching = stringResource(MR.strings.neiro_tracking_searching, MANGABAKA)
    val said = (trackers.map { it.name } + searching).joinToString()
    Box(Modifier.clearAndSetSemantics { contentDescription = said }) {
        Names { trackers.forEach { AskedTracker(it, isDimmed = true) } }
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
            WorkLine(Modifier.offset(y = LINE_UNDER).fillMaxWidth())
        }
    }
}

/** The menu of [items], none without any. It takes no more height than the logos beside it. */
@Composable
private fun More(items: List<HomeMenuItem>) {
    if (items.isEmpty()) return
    Box(Modifier.size(34.dp, LOGO).wrapContentSize(Alignment.CenterStart, unbounded = true)) {
        HomeMenuBox(items) { open ->
            IconButton(onClick = open, Modifier.size(48.dp)) {
                Icon(
                    MaterialSymbols.Rounded.MoreVert,
                    contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                    tint = lookColors.mid,
                )
            }
        }
    }
}

/** [no], and Track, which held does it privately on those of [trackers] that can. */
@Composable
private fun TrackButtons(
    no: String,
    onNo: () -> Unit,
    trackers: List<Tracker>,
    manga: Manga,
    actions: PopupActions,
    onButton: (LayoutCoordinates) -> Unit,
) {
    val label = stringResource(MR.strings.action_track)
    val colors = movingCoverColors(manga.asMangaCover())
    HoldToTrack(trackers, onTrack = { actions.onTrack(true) }) { hold ->
        val track = { actions.onTrack(false) }
        appLook.trayButtons(
            no = no,
            onNo = onNo,
            button = MainButton(label, null, label, colors.container, colors.content, track, hold = hold),
            modifier = Modifier.onPlaced(onButton),
        )
    }
}

/** "Manhwa · 2023" */
@Composable
internal fun factsOf(match: Match): String {
    val locale = LocalLocale.current
    val type = match.type.trim().replace('_', ' ').toLowerCase(locale).capitalize(locale)
    return listOfNotNull(type.ifEmpty { null }, match.year?.toString()?.localDigits()).dotted()
}

@Composable
internal fun EntryCover(match: Match, width: Dp, height: Dp = width * 1.5f) {
    val modifier = Modifier.size(width, height).clearAndSetSemantics {}
    if (match.cover.isEmpty()) {
        Spacer(modifier.background(lookColors.ink.copy(alpha = 0.12f), lookCoverShape(MaterialTheme.shapes.small)))
        return
    }
    CompositionLocalProvider(LocalCoversFly provides false) {
        // Of no series of the app: only its address counts
        val cover =
            MangaCover(mangaId = -1, sourceId = -1, isMangaFavorite = false, url = match.cover, lastModified = null)
        appLook.cover(cover, match.title, modifier)
    }
}

@Composable
private fun Statuses(title: String, all: List<ListStatus>, now: ListStatus?, actions: PopupActions) =
    Column(Modifier.padding(bottom = 6.dp, end = RIM).selectableGroup()) {
        TitleRow(title, actions.onClose)
        all.forEach { status ->
            val isNow = status == now
            val label = stringResource(status.label)
            val style = MaterialTheme.typography.bodyMedium
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(isNow, role = Role.RadioButton) { actions.onStatus(status) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = appLook.margin),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    color = if (isNow) lookColors.accent else lookColors.ink,
                    style = appLook.fitted(if (isNow) style.copy(fontWeight = FontWeight.Bold) else style, label),
                )
                if (isNow) {
                    Icon(
                        MaterialSymbols.Rounded.Check,
                        contentDescription = null,
                        tint = lookColors.accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

@Composable
private fun Scores(title: String, now: Int?, actions: PopupActions) =
    Column(Modifier.padding(bottom = 6.dp, end = RIM).selectableGroup()) {
        val margin = appLook.margin
        TitleRow(title, actions.onClose)
        (1..10).chunked(ACROSS).forEach { row ->
            Row(Modifier.padding(horizontal = margin - 8.dp)) {
                row.forEach { points ->
                    ScoreCell(points, points == now, Modifier.weight(1f)) { actions.onScore(points) }
                }
            }
        }
        if (now != null) {
            Box(
                Modifier
                    .padding(start = margin - 12.dp)
                    .selectable(false, role = Role.RadioButton) { actions.onScore(0) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) { Quiet(stringResource(MR.strings.neiro_tracking_no_score)) }
        }
    }

@Composable
private fun ScoreCell(points: Int, isNow: Boolean, modifier: Modifier, onClick: () -> Unit) = Box(
    modifier.selectable(isNow, role = Role.RadioButton, onClick = onClick).heightIn(min = 48.dp),
    contentAlignment = Alignment.Center,
) {
    val ground = if (isNow) Modifier.background(lookColors.accent, appLook.swatchShape) else Modifier
    Box(Modifier.sizeIn(minWidth = 36.dp, minHeight = 36.dp).then(ground), contentAlignment = Alignment.Center) {
        Text(
            text = "$points".localDigits(),
            color = if (isNow) lookColors.onAccent else lookColors.ink,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
        )
    }
}

/** Whether a series comes off all trackers, and with the box ticked off the lists there. */
@Composable
internal fun StopTracking(page: PageTracking) {
    val state = page.state.value as? TrackState.Tracked
    val names = remember { page.namesOf(state?.on.orEmpty().filter { it.site != null }.map { it.trackerId }) }
    val context = LocalContext.current.applicationContext
    StopTrackingDialog(names, onDismissRequest = { page.isStopping = false }) { isOffLists ->
        page.isStopping = false
        page.tracking.stop(isOffLists) { left ->
            context.toast(context.stringResource(MR.strings.neiro_tracking_left, left.joinToString()))
        }
    }
}

@Composable
private fun StopTrackingDialog(
    names: List<String>,
    onDismissRequest: () -> Unit,
    onStop: (isOffLists: Boolean) -> Unit,
) {
    var isOffLists by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.neiro_tracking_stop_ask)) },
        text = if (names.isEmpty()) {
            null
        } else {
            {
                LabeledCheckbox(
                    label = stringResource(MR.strings.track_delete_remote_text, names.joinToString()),
                    checked = isOffLists,
                    onCheckedChange = { isOffLists = it },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
        confirmButton = {
            TextButton(onClick = { onStop(isOffLists) }) { Text(stringResource(MR.strings.action_ok)) }
        },
    )
}

private val LOGO = 28.dp
private const val ACROSS = 5

/** What the line down the popup's side takes. */
private val RIM = 8.dp
