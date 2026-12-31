package neiro.track

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.delay
import neiro.look.appLook
import neiro.look.lookColors
import neiro.story.Quiet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * As many of the [rows] as fit on the screen, each with the user's cover beside the one of its match. The others come in
 * once these are settled, so that none is that he didn't see.
 */
@Composable
internal fun CheckRows(
    rows: List<TrackItem.Row>,
    choices: ReadyChoices.Choices,
    sight: CheckSight,
    onOpen: (TrackItem.Row) -> Unit,
    onTick: (TrackItem.Row, isTicked: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier.fillMaxSize()) {
    LaunchedEffect(sight, sight.rows, sight.isPressed) {
        while (!sight.isPressed) delay(sight.look() ?: break)
    }
    Row(Modifier.padding(horizontal = appLook.margin).padding(top = 14.dp, bottom = 2.dp)) {
        val style = MaterialTheme.typography.bodySmall
        Quiet(stringResource(MR.strings.label_library), Modifier.width(COVER + GAP), style = style)
        Quiet(MANGABAKA, style = style)
    }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val height = rowHeight()
        val columns = (maxWidth / (COLUMN * LocalDensity.current.fontScale.coerceAtLeast(1f))).toInt().coerceAtLeast(1)
        val shown = rows.take((maxHeight / height).toInt().coerceAtLeast(1) * columns)
        SideEffect { if (sight.rows != shown) sight.show(shown) }
        Column(
            Modifier
                .pointerInput(sight) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (sight.isJustMoved) down.consume()
                    }
                }
                .then(if (maxHeight < height) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        ) {
            shown.chunked(columns).forEach { across ->
                Row {
                    across.forEach { row ->
                        key(row.series.id) {
                            val isTicked = row.isTicked(choices) && row.on.isNotEmpty()
                            CheckRow(row, isTicked, onOpen, onTick, Modifier.weight(1f).height(height))
                        }
                    }
                    repeat(columns - across.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** The same for all, whatever is in them: so the number that fit is known before any is there. */
@Composable
private fun rowHeight(): Dp {
    val type = MaterialTheme.typography
    val words =
        with(LocalDensity.current) { type.titleMedium.lineHeight.toDp() * 2 + type.bodyMedium.lineHeight.toDp() }
    return maxOf(COVER * 1.5f, words + 4.dp) + GAP_ROWS
}

/** A tap opens the series, one at its end ticks it. TalkBack reads it as one box to tick, with both titles. */
@Composable
private fun CheckRow(
    row: TrackItem.Row,
    isTicked: Boolean,
    onOpen: (TrackItem.Row) -> Unit,
    onTick: (TrackItem.Row, isTicked: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val match = row.match ?: return
    val facts = factsOf(match)
    val said = listOf(row.series.title, "$MANGABAKA: ${match.title}", facts).filter { it.isNotEmpty() }.joinToString()
    // It would go nowhere
    val tick = { onTick(row, !isTicked) }.takeIf { row.on.isNotEmpty() }
    Row(
        modifier.ticked(said, isTicked, tick) { onOpen(row) }.padding(start = appLook.margin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).alpha(if (isTicked) 1f else DIMMED),
            horizontalArrangement = Arrangement.spacedBy(GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            appLook.cover(row.series.cover, row.series.title, Modifier.size(COVER, COVER * 1.5f))
            EntryCover(match, COVER)
            Column(Modifier.padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = row.series.title,
                    color = lookColors.ink,
                    style = appLook.fitted(MaterialTheme.typography.titleMedium, row.series.title),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (facts.isNotEmpty()) {
                    val size = MaterialTheme.typography.bodyMedium.fontSize
                    Quiet(facts, autoSize = TextAutoSize.StepBased(minFontSize = size * 0.7f, maxFontSize = size))
                }
            }
        }
        RowTick(isTicked, tick, Modifier.fillMaxHeight())
    }
}

/** Where the ticked ones go of the trackers [checkOn], and the button for as many as the user saw. */
@Composable
internal fun CheckFoot(
    sight: CheckSight,
    choices: ReadyChoices.Choices,
    checkOn: List<Tracker>,
    to: TrackTo,
    onTo: (TrackTo) -> Unit,
    onAnswer: (Collection<Long>) -> Unit,
) {
    val ready = sight.ready
    // Until then it says what it will do
    val about = sight.rows.filter { it.on.isNotEmpty() && (ready.isEmpty() || it.series.id in ready) }
    val count = about.count { it.isTicked(choices) }
    TrackFoot(
        trackers = checkOn,
        to = to,
        onTo = onTo,
        label = when {
            count > 0 -> stringResource(MR.strings.neiro_track_count, count)
            about.isEmpty() -> stringResource(MR.strings.action_track)
            else -> stringResource(MR.strings.neiro_tracking_none)
        },
        isReady = ready.isNotEmpty() && about.isNotEmpty(),
        onClick = { onAnswer(if (sight.isPressed) sight.ready else sight.forTap()) },
        button = Modifier.pointerInput(sight) {
            awaitEachGesture {
                val _ = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                sight.press(true)
                try {
                    do {
                        // Its click comes before that
                        val now = awaitPointerEvent(PointerEventPass.Final)
                    } while (now.changes.any { it.pressed })
                } finally {
                    sight.press(false)
                }
            }
        },
    )
}

private val COVER = 64.dp
private val GAP = 10.dp
private val GAP_ROWS = 16.dp

/** No narrower than this are two beside each other. */
private val COLUMN = 360.dp
