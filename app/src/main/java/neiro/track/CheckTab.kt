package neiro.track

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.track.Tracker
import kotlinx.coroutines.delay
import neiro.look.Checkbox
import neiro.look.HorizontalDivider
import neiro.look.MainButton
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
    unticked: Set<Long>,
    sight: CheckSight,
    onOpen: (TrackItem.Row) -> Unit,
    onTick: (mangaId: Long, isTicked: Boolean) -> Unit,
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
                            val isTicked = row.series.id !in unticked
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
    onTick: (mangaId: Long, isTicked: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val match = row.match ?: return
    val facts = factsOf(match)
    val said = listOf(row.series.title, "$MANGABAKA: ${match.title}", facts).filter { it.isNotEmpty() }.joinToString()
    val open = stringResource(MR.strings.neiro_explorer_open)
    val tick = { onTick(row.series.id, !isTicked) }
    Row(
        modifier
            .clearAndSetSemantics {
                contentDescription = said
                role = Role.Checkbox
                toggleableState = ToggleableState(isTicked)
                onClick {
                    tick()
                    true
                }
                customActions = listOf(
                    CustomAccessibilityAction(open) {
                        onOpen(row)
                        true
                    },
                )
            }
            .clickable { onOpen(row) }
            .padding(start = appLook.margin),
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
        Box(
            Modifier
                .toggleable(isTicked) { tick() }
                .fillMaxHeight()
                .widthIn(min = 48.dp)
                .padding(start = 12.dp, end = appLook.margin),
            Alignment.Center,
        ) { Checkbox(isTicked, onCheckedChange = null) }
    }
}

/** Where the ticked ones go, and the button for as many as the user saw. */
@Composable
internal fun CheckFoot(
    sight: CheckSight,
    unticked: Set<Long>,
    tracker: (Long) -> Tracker?,
    onAnswer: (Collection<Long>) -> Unit,
) {
    val ready = sight.ready
    // Until then it says what it will do
    val about = sight.rows.filter { ready.isEmpty() || it.series.id in ready }
    val count = about.count { it.series.id !in unticked }
    val label = if (count >
        0
    ) {
        stringResource(MR.strings.neiro_track_count, count)
    } else {
        stringResource(MR.strings.neiro_tracking_none)
    }
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    Column(Modifier.fillMaxWidth().windowInsetsPadding(sides), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalDivider()
        Row(Modifier.widthIn(max = 720.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.padding(start = appLook.margin, end = 8.dp).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                sight.rows.flatMapTo(LinkedHashSet()) { it.on.keys }.mapNotNull(tracker)
                    .forEach { ListLogo(it, isListed = true, 22.dp) }
            }
            val button = MainButton(
                label = label,
                number = null,
                together = label,
                container = lookColors.accent,
                content = lookColors.onAccent,
                onClick = { onAnswer(if (sight.isPressed) sight.ready else sight.forTap()) },
                enabled = ready.isNotEmpty(),
            )
            appLook.mainButton(
                button,
                Modifier.weight(1f).pointerInput(sight) {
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
    }
}

private val COVER = 64.dp
private val GAP = 10.dp
private val GAP_ROWS = 16.dp

/** No narrower than this are two beside each other. */
private val COLUMN = 360.dp
