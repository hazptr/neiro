package neiro.track

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.data.track.Tracker
import neiro.look.Quiet
import neiro.look.Word
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** A series on the page about the scan. TalkBack reads it as one, with what its button does among its actions. */
@Composable
internal fun TrackRow(
    row: TrackItem.Row,
    tracker: (Long) -> Tracker?,
    onOpen: (TrackItem.Row) -> Unit,
    onAct: (TrackItem.Row, Act) -> Unit,
    modifier: Modifier = Modifier,
) {
    val words = row.say?.let { wordsOf(it) }
    val act = row.act?.let { it to stringResource(it.label) }
    val on = row.on.filterValues { it == OnTracker.TRACKED }.keys.mapNotNull { tracker(it)?.name }
    val said = listOfNotNull(row.series.title, on.joinToString().ifEmpty { null }, words).joinToString()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onOpen(row) }
            .semantics {
                contentDescription = said
                if (act == null || row.isBusy) return@semantics
                customActions = listOf(
                    CustomAccessibilityAction(act.second) {
                        onAct(row, act.first)
                        true
                    },
                )
            }
            .padding(horizontal = appLook.margin, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SeriesOf(row, Modifier.weight(1f).clearAndSetSemantics {}) {
            Facts(row.on.mapNotNull { (id, how) -> tracker(id)?.let { it to how } }, words)
        }
        if (act == null) return@Row
        Word(
            text = act.second,
            onClick = { onAct(row, act.first) },
            modifier = Modifier.offset(x = 12.dp).clearAndSetSemantics {},
            color = if (act.first == Act.UNDO) lookColors.mid else lookColors.accent,
            enabled = !row.isBusy,
        )
    }
}

/** The cover and the title of a [row]'s series, and [facts] under that. */
@Composable
internal fun SeriesOf(row: TrackItem.Row, modifier: Modifier, facts: @Composable () -> Unit) = Row(
    modifier,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    appLook.cover(row.series.cover, row.series.title, Modifier.width(48.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = row.series.title,
            color = lookColors.ink,
            style = appLook.fitted(MaterialTheme.typography.titleMedium, row.series.title),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        facts()
    }
}

/** The logos, dim where it isn't, and the words, under them where they don't fit beside them. */
@Composable
internal fun Facts(on: List<Pair<Tracker, OnTracker>>, words: String?) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    if (on.isNotEmpty()) {
        Row(Modifier.padding(vertical = 1.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            on.forEach { (tracker, how) -> ListLogo(tracker, how == OnTracker.TRACKED, 22.dp) }
        }
    }
    // A tracker's own words may be many
    if (words != null) Quiet(words, Modifier.heightIn(min = 22.dp), maxLines = 3)
}

@Composable
internal fun wordsOf(say: Say): String = when (say) {
    Say.Tracking -> stringResource(MR.strings.manga_tracking_tab)

    Say.Queued -> stringResource(MR.strings.neiro_queue_queued)

    is Say.Will -> listOfNotNull(
        if (say.isByTitle) stringResource(MR.strings.neiro_match_title_only) else null,
        when (val read = say.read) {
            ReadTo.Nothing -> stringResource(MR.strings.plan_to_read)

            ReadTo.End -> stringResource(MR.strings.completed)

            is ReadTo.Chapter -> listOfNotNull(
                stringResource(MR.strings.reading),
                read.number.takeIf { it > 0 }
                    ?.let { stringResource(MR.strings.neiro_track_chapter, formatChapterNumber(it)) },
            ).dotted()
        },
    ).dotted()

    is Say.Missing -> stringResource(MR.strings.neiro_not_tracked_missing, say.on)

    is Say.Why -> when (say.reason) {
        NotTracked.SEVERAL_MATCHES -> stringResource(MR.strings.neiro_not_tracked_several)

        NotTracked.NO_MATCH -> stringResource(MR.strings.neiro_not_tracked_no_match)

        NotTracked.NO_LINKS -> stringResource(MR.strings.neiro_not_tracked_no_links)

        NotTracked.TRACKER_UNREACHED, NotTracked.MANGABAKA_UNREACHED, NotTracked.SOURCE_UNREACHED ->
            stringResource(MR.strings.exception_unknown_host, say.of)

        NotTracked.LOGGED_OUT -> stringResource(MR.strings.neiro_not_tracked_logged_out, say.of)

        NotTracked.REFUSED -> say.words ?: stringResource(MR.strings.neiro_tracking_failed, say.of)

        NotTracked.REMOVED -> stringResource(MR.strings.neiro_not_tracked_removed)

        NotTracked.SKIPPED -> stringResource(MR.strings.neiro_not_tracked_skipped)

        NotTracked.UNSURE -> stringResource(MR.strings.neiro_match_title_only)
    }
}

private val Act.label: StringResource
    get() = when (this) {
        Act.UNDO -> MR.strings.neiro_action_undo
        Act.CHOOSE -> MR.strings.neiro_setup_choose
        Act.SEARCH -> MR.strings.action_search
        Act.RETRY -> MR.strings.action_retry
        Act.LOG_IN -> MR.strings.neiro_not_tracked_log_in
        Act.TRACK -> MR.strings.action_track
    }
