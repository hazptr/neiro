package neiro.track

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.track.Tracker
import neiro.look.Checkbox
import neiro.look.appLook
import neiro.look.dotted
import neiro.tray.WorkLine
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** A [tracker] and what a series is there, or can be; [mark] is null where there is nothing to select. */
internal class TrackerCell(
    val tracker: Tracker,
    val state: String,
    val color: Color,
    val touch: Modifier,
    val mark: Boolean? = null,
    val isFaint: Boolean = false,
    /** Its entry is being looked for. */
    val isAsked: Boolean = false,
)

/**
 * [cells] in a room [width] wide: beside each other, or under each other where their words need it. [gap] is between them,
 * [pad] within each.
 */
@Composable
internal fun TrackerCells(
    cells: List<TrackerCell>,
    width: Dp,
    modifier: Modifier = Modifier,
    gap: Dp = 0.dp,
    pad: Dp = 0.dp,
) {
    val across = cells.size.coerceIn(1, MOST_ACROSS)
    val style = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val states = cells.map { it.state }
    val isStacked = across > 1 && remember(states, width, density, style) {
        val room = with(density) { ((width - gap * (across - 1)) / across - pad * 2).roundToPx() }
        density.fontScale >= LARGE || states.any {
            measurer.measure(it, style, constraints = Constraints(maxWidth = room)).lineCount > 2
        }
    }
    Column(modifier) {
        if (across == 1 || isStacked) {
            cells.forEach { CellRow(it, pad, if (isStacked) 48.dp else 40.dp) }
            return@Column
        }
        cells.chunked(across).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { Cell(it, pad, Modifier.weight(1f)) }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Cell(cell: TrackerCell, pad: Dp, modifier: Modifier) = Column(
    modifier.then(cell.touch).heightIn(min = 60.dp).padding(horizontal = pad, vertical = pad.coerceAtLeast(4.dp)),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    Row(
        Modifier.height(32.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CellLogo(cell)
        Mark(cell)
    }
    CellState(cell)
}

@Composable
private fun CellRow(cell: TrackerCell, pad: Dp, height: Dp) = Row(
    cell.touch.fillMaxWidth().heightIn(min = height).padding(horizontal = pad),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    CellLogo(cell)
    Box(Modifier.weight(1f)) { CellState(cell) }
    Mark(cell)
}

@Composable
private fun CellLogo(cell: TrackerCell) =
    TrackerLogo(cell.tracker, 32.dp, Modifier.alpha(if (cell.isFaint) FAINT else 1f).clearAndSetSemantics {})

@Composable
private fun CellState(cell: TrackerCell) = Text(
    text = cell.state,
    color = cell.color,
    style = appLook.fitted(MaterialTheme.typography.bodySmall, cell.state),
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun Mark(cell: TrackerCell) {
    if (cell.isAsked) {
        WorkLine(Modifier.width(28.dp))
    } else if (cell.mark != null) {
        Checkbox(cell.mark, onCheckedChange = null, Modifier.size(24.dp))
    }
}

/** What the entry [on] is on the user's list, or will be for a series read as far as [place]. */
@Composable
internal fun stateOf(tracker: Tracker, on: FoundOn, place: Double?): String {
    val listed = on.listed
    return when {
        on.state == FoundOn.State.NOT_FOUND -> stringResource(MR.strings.neiro_tracking_not_found)
        on.state == FoundOn.State.NO_ANSWER -> stringResource(MR.strings.neiro_tracking_no_answer)
        listed != null -> placeOn(tracker, listed.status, listed.place)
        place == null -> stringResource(MR.strings.plan_to_read)
        else -> placeOn(tracker, tracker.getReadingStatus(), place)
    }
}

/** "On hold · Ch. 8" */
@Composable
private fun placeOn(tracker: Tracker, status: Long, place: Double): String = listOfNotNull(
    tracker.getStatus(status)?.let { stringResource(it) },
    chapterText(place).takeIf { place > 0 },
).dotted()

private const val MOST_ACROSS = 3
private const val LARGE = 1.5f
private const val FAINT = 0.4f
