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
import neiro.look.Quiet
import neiro.look.appLook
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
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
                            // One he said nothing of is still to be compared
                            val isOut = row.on.isEmpty() || choices.ticks[row.series.id] == false
                            CheckRow(row, isTicked, isOut, onOpen, onTick, Modifier.weight(1f).height(height))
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
        with(LocalDensity.current) { type.titleMedium.lineHeight.toDp() * 2 + type.bodyMedium.lineHeight.toDp() * 2 }
    return maxOf(COVER * 1.5f, words + GAP_WORDS * 3) + GAP_ROWS
}

/** A tap opens the series, one at its end ticks it. One that [is out][isOut] is dimmed. TalkBack reads it as one box to tick, with both titles. */
@Composable
private fun CheckRow(
    row: TrackItem.Row,
    isTicked: Boolean,
    isOut: Boolean,
    onOpen: (TrackItem.Row) -> Unit,
    onTick: (TrackItem.Row, isTicked: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val match = row.match ?: return
    val facts = factsOf(match)
    val why = whyOf(match)
    val said = listOf(row.series.title, "$MANGABAKA: ${match.title}", facts, why).filter {
        it.isNotEmpty()
    }.joinToString()
    // It would go nowhere
    val tick = { onTick(row, !isTicked) }.takeIf { row.on.isNotEmpty() }
    Row(
        modifier.ticked(said, isTicked, tick) { onOpen(row) }.padding(start = appLook.margin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).alpha(if (isOut) DIMMED else 1f),
            horizontalArrangement = Arrangement.spacedBy(GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            appLook.cover(row.series.cover, row.series.title, Modifier.size(COVER, COVER * 1.5f))
            EntryCover(match, COVER)
            Column(Modifier.padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(GAP_WORDS)) {
                Text(
                    text = row.series.title,
                    color = lookColors.ink,
                    style = appLook.fitted(MaterialTheme.typography.titleMedium, row.series.title),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val size = MaterialTheme.typography.bodyMedium.fontSize
                val fitted = TextAutoSize.StepBased(minFontSize = size * 0.7f, maxFontSize = size)
                if (facts.isNotEmpty()) Quiet(facts, autoSize = fitted)
                Quiet(why, color = if (match.doubt == null) lookColors.mid else lookColors.ink, autoSize = fitted)
            }
        }
        RowTick(isTicked, tick, Modifier.fillMaxHeight())
    }
}

/** What speaks against [match] being the series, else what it was found by. */
@Composable
private fun whyOf(match: Match): String {
    val chapters = match.chapters
    return when (match.doubt) {
        null -> stringResource(
            if (match.isByAuthor) MR.strings.neiro_match_title_author else MR.strings.neiro_match_title_only,
        )

        Doubt.LINKED -> stringResource(MR.strings.neiro_match_linked)

        Doubt.COLOR -> stringResource(MR.strings.neiro_match_color)

        Doubt.ONE_SHOT -> stringResource(MR.strings.neiro_match_one_shot)

        Doubt.SPIN_OFF -> stringResource(MR.strings.neiro_match_spin_off)

        Doubt.FAN_COMIC -> stringResource(MR.strings.neiro_match_fan_comic)

        Doubt.BOOK -> stringResource(MR.strings.neiro_match_book)

        Doubt.NOVEL -> stringResource(MR.strings.neiro_match_novel)

        Doubt.EDITION -> stringResource(MR.strings.neiro_match_edition)

        Doubt.SEASON -> stringResource(MR.strings.neiro_match_season)

        Doubt.AUTHOR -> stringResource(MR.strings.neiro_match_author)

        Doubt.CHAPTERS ->
            pluralStringResource(MR.plurals.neiro_match_chapters, chapters!!.here, chapters.here, chapters.there)
    }
}

/**
 * Where the ticked ones go of the trackers [checkOn], and the button for as many as the user saw: without a tick it goes on
 * to the next of the [rows].
 */
@Composable
internal fun CheckFoot(
    sight: CheckSight,
    rows: List<TrackItem.Row>,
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
    val isNoneOfThese = about.isNotEmpty() && about.all { choices.ticks[it.series.id] == false }
    val goesOn = about.any { choices.ticks[it.series.id] == false } ||
        (about.isNotEmpty() && rows.count { it.on.isNotEmpty() } > about.size)
    TrackFoot(
        trackers = checkOn,
        to = to,
        onTo = onTo,
        label = when {
            count > 0 -> stringResource(MR.strings.neiro_track_count, count)
            isNoneOfThese -> stringResource(MR.strings.neiro_tracking_none)
            goesOn -> stringResource(MR.strings.onboarding_action_next)
            else -> stringResource(MR.strings.action_track)
        },
        isReady = ready.isNotEmpty() && (count > 0 || goesOn),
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
private val GAP_WORDS = 4.dp

/** No narrower than this are two beside each other. */
private val COLUMN = 360.dp
