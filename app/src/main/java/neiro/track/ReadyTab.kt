package neiro.track

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.track.Tracker
import neiro.look.AlertDialog
import neiro.look.Checkbox
import neiro.look.MainButton
import neiro.look.Switch
import neiro.look.appLook
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

/** A series that only waits for the user's tap, and how it will stand on the lists. One that would go nowhere can't be ticked. */
@Composable
internal fun ReadyRow(
    row: TrackItem.Row,
    isTicked: Boolean,
    onOpen: (TrackItem.Row) -> Unit,
    onTick: (TrackItem.Row, isTicked: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val words = row.say?.let { wordsOf(it) }
    val goesOn = row.on.isNotEmpty()
    val isOn = isTicked && goesOn
    val tick = { onTick(row, !isTicked) }.takeIf { goesOn }
    val said = listOfNotNull(row.series.title, words).joinToString()
    Row(
        modifier.fillMaxWidth().ticked(said, isOn, tick) { onOpen(row) }.padding(start = appLook.margin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SeriesOf(row, Modifier.weight(1f).padding(vertical = 7.dp).alpha(if (isOn) 1f else DIMMED)) {
            Facts(emptyList(), words)
        }
        RowTick(isOn, tick)
    }
}

/** A row that a tap opens and a tick at its end picks. TalkBack reads it as one box to tick, whose words are [said]. */
@Composable
internal fun Modifier.ticked(said: String, isTicked: Boolean, onTick: (() -> Unit)?, onOpen: () -> Unit): Modifier {
    val open = stringResource(MR.strings.neiro_explorer_open)
    return clearAndSetSemantics {
        contentDescription = said
        role = Role.Checkbox
        toggleableState = ToggleableState(isTicked)
        if (onTick == null) {
            disabled()
        } else {
            onClick {
                onTick()
                true
            }
        }
        customActions = listOf(
            CustomAccessibilityAction(open) {
                onOpen()
                true
            },
        )
    }.clickable(onClick = onOpen)
}

/** The tick at a row's end, null where it can't be changed. */
@Composable
internal fun RowTick(isTicked: Boolean, onTick: (() -> Unit)?, modifier: Modifier = Modifier) = Box(
    Modifier
        .toggleable(isTicked, enabled = onTick != null) { onTick?.invoke() }
        .then(modifier)
        .heightIn(min = 48.dp)
        .widthIn(min = 48.dp)
        .padding(start = 12.dp, end = appLook.margin),
    Alignment.Center,
) { Checkbox(isTicked, onCheckedChange = null, enabled = onTick != null) }

/** The trackers the ready [rows] go on, which a tap on them changes, and the button for the ticked ones. */
@Composable
internal fun ReadyFoot(
    rows: List<TrackItem.Row>,
    turned: Set<Long>,
    readyOn: List<Tracker>,
    to: TrackTo,
    onTo: (TrackTo) -> Unit,
    onTrack: (Collection<Long>) -> Unit,
) {
    val picked = remember(rows, turned) { rows.filter { it.on.isNotEmpty() && it.isTicked(turned) } }
    var isOpen by remember { mutableStateOf(false) }
    TrackFoot(
        on = readyOn.filter { it.id !in to.off && (!to.isPrivate || it.supportsPrivateTracking) },
        label = if (picked.isEmpty()) {
            stringResource(MR.strings.action_track)
        } else {
            stringResource(MR.strings.neiro_track_count, picked.size)
        },
        isReady = picked.isNotEmpty(),
        onClick = { onTrack(picked.map { it.series.id }) },
        off = readyOn,
        onTrackers = { isOpen = true }.takeIf { readyOn.size > 1 || readyOn.any { it.supportsPrivateTracking } },
    )
    if (!isOpen) return
    TrackersDialog(readyOn, to, onDismissRequest = { isOpen = false }) {
        isOpen = false
        onTo(it)
    }
}

/**
 * Where series go ([on], changed by [onTrackers] where they can be), and the button that has them tracked. Those [off] are
 * there while there is no other.
 */
@Composable
internal fun TrackFoot(
    on: List<Tracker>,
    label: String,
    isReady: Boolean,
    onClick: () -> Unit,
    button: Modifier = Modifier,
    off: List<Tracker> = emptyList(),
    onTrackers: (() -> Unit)? = null,
) {
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    val trackers = stringResource(MR.strings.label_tracker_section)
    Column(
        // The rows go on under it
        Modifier.fillMaxWidth().background(lookColors.bg).windowInsetsPadding(sides),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalDivider()
        Row(Modifier.widthIn(max = 720.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .then(
                        if (onTrackers == null) {
                            Modifier.clearAndSetSemantics {}
                        } else {
                            Modifier
                                .clickable(role = Role.Button, onClick = onTrackers)
                                .clearAndSetSemantics {
                                    contentDescription = (listOf(trackers) + on.map { it.name }).joinToString()
                                    role = Role.Button
                                    onClick {
                                        onTrackers()
                                        true
                                    }
                                }
                        },
                    )
                    .heightIn(min = 48.dp)
                    .padding(start = appLook.margin, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                on.ifEmpty { off }.forEach { ListLogo(it, isListed = on.isNotEmpty(), 22.dp) }
            }
            val main = MainButton(
                label = label,
                number = null,
                together = label,
                container = lookColors.accent,
                content = lookColors.onAccent,
                onClick = onClick,
                enabled = isReady,
            )
            appLook.mainButton(main, Modifier.weight(1f).then(button))
        }
    }
}

/** Which of [trackers] the ready ones go on, and whether privately, which leaves only those that can. */
@Composable
private fun TrackersDialog(
    trackers: List<Tracker>,
    to: TrackTo,
    onDismissRequest: () -> Unit,
    onTo: (TrackTo) -> Unit,
) {
    var now by remember { mutableStateOf(to) }
    fun canGoOn(tracker: Tracker) = !now.isPrivate || tracker.supportsPrivateTracking
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.label_tracker_section)) },
        text = { TrackersToPick(trackers, now) { now = it } },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
        confirmButton = {
            TextButton(
                onClick = { onTo(now) },
                enabled = trackers.any { it.id !in now.off && canGoOn(it) },
            ) { Text(stringResource(MR.strings.action_ok)) }
        },
    )
}

/** What the dialog has in it. */
@Composable
internal fun TrackersToPick(trackers: List<Tracker>, to: TrackTo, onTo: (TrackTo) -> Unit) = Column(
    Modifier.verticalScroll(rememberScrollState()),
) {
    trackers.forEach { tracker ->
        val canGoOn = !to.isPrivate || tracker.supportsPrivateTracking
        val isOn = canGoOn && tracker.id !in to.off
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(isOn, enabled = canGoOn, role = Role.Checkbox) {
                    onTo(to.copy(off = if (it) to.off - tracker.id else to.off + tracker.id))
                }
                .heightIn(min = 48.dp)
                .alpha(if (canGoOn) 1f else DIMMED),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(isOn, onCheckedChange = null)
            ListLogo(tracker, isListed = true)
            Text(tracker.name, color = lookColors.ink, style = MaterialTheme.typography.bodyLarge)
        }
    }
    if (trackers.none { it.supportsPrivateTracking }) return@Column
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(to.isPrivate, role = Role.Switch) { onTo(to.copy(isPrivate = it)) }
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(MR.strings.action_toggle_private_on),
            modifier = Modifier.weight(1f),
            color = lookColors.ink,
            style = MaterialTheme.typography.bodyLarge,
        )
        Switch(to.isPrivate, onCheckedChange = null)
    }
}
