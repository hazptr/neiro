package neiro.track

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.track.TrackInfoItemMenu
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.ui.manga.track.TrackItem
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.datetime.toJavaLocalDate
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import mihon.presentation.core.util.isTabletUi
import neiro.look.LocalLook
import neiro.look.Look
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookMotion
import neiro.story.Quiet
import tachiyomi.domain.track.model.Track
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LocalSheetOpened
import tachiyomi.presentation.core.i18n.stringResource
import java.time.format.DateTimeFormatter

/** Where the series stands on each tracker, in place of Mihon's of the same name: a tap on something changes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackInfoDialogHome(
    trackItems: List<TrackItem>,
    dateFormat: DateTimeFormatter,
    onStatusClick: (TrackItem) -> Unit,
    onChapterClick: (TrackItem) -> Unit,
    onScoreClick: (TrackItem) -> Unit,
    onStartDateEdit: (TrackItem) -> Unit,
    onEndDateEdit: (TrackItem) -> Unit,
    onNewSearch: (TrackItem) -> Unit,
    onOpenInBrowser: (TrackItem) -> Unit,
    onRemoved: (TrackItem) -> Unit,
    onCopyLink: (TrackItem) -> Unit,
    onTogglePrivate: (TrackItem) -> Unit,
    matched: Set<Long> = matchedOf(trackItems.firstNotNullOfOrNull { it.track?.mangaId }),
) {
    val look = appLook
    val timeZone = LocalContext.current.appGraph.timeZoneContext.currentTimeZone()
    val name = stringResource(MR.strings.manga_tracking_tab)
    val isTablet = isTabletUi()
    Column(
        modifier = Modifier
            // Before the sheet is open each change of size starts its way up again
            .then(if (LocalSheetOpened.current) Modifier.animateContentSize(lookMotion.slide()) else Modifier)
            .fillMaxWidth()
            .semantics { paneTitle = name },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The other looks have theirs on every sheet
        if (!isTablet && LocalLook.current == Look.MATERIAL) {
            BottomSheetDefaults.DragHandle(Modifier.clearAndSetSemantics {})
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(start = look.margin, top = if (isTablet) 20.dp else 0.dp, end = look.margin, bottom = 16.dp),
        ) {
            trackItems.forEachIndexed { at, item ->
                key(item.tracker.id) {
                    Column(look.sheetGroup(isFirst = at == 0).fillMaxWidth()) {
                        val track = item.track
                        if (track == null) {
                            AddRow(item.tracker) { onNewSearch(item) }
                            return@Column
                        }
                        Row(Modifier.heightIn(min = HEAD), verticalAlignment = Alignment.CenterVertically) {
                            TrackerLogo(
                                item.tracker,
                                LOGO,
                                onClick = { onOpenInBrowser(item) },
                                onLongClick = { onCopyLink(item) },
                            )
                            EntryTitle(track, Modifier.weight(1f)) { onNewSearch(item) }
                            Box(Modifier.offset(x = 12.dp)) {
                                CompositionLocalProvider(LocalContentColor provides lookColors.mid) {
                                    TrackInfoItemMenu(
                                        onOpenInBrowser = { onOpenInBrowser(item) },
                                        onRemoved = { onRemoved(item) },
                                        onCopyLink = { onCopyLink(item) },
                                        private = track.private,
                                        onTogglePrivate = { onTogglePrivate(item) }
                                            .takeIf { item.tracker.supportsPrivateTracking },
                                    )
                                }
                            }
                        }
                        if (item.tracker.id in matched) {
                            LogoWords(
                                stringResource(MR.strings.neiro_tracking_via, MANGABAKA),
                                Modifier.padding(bottom = 10.dp),
                            )
                        }
                        val hasScore = item.tracker.getScoreList().isNotEmpty()
                        val hasDates = item.tracker.supportsReadingDates
                        Facts(
                            listOfNotNull(
                                Fact(
                                    MR.strings.status,
                                    item.tracker.getStatus(track.status)?.let { stringResource(it) },
                                ) { onStatusClick(item) },
                                Fact(MR.strings.chapters, progress(track)) { onChapterClick(item) },
                                Fact(
                                    MR.strings.score,
                                    item.tracker.displayScore(track).localDigits().takeIf { track.score != 0.0 },
                                ) { onScoreClick(item) }.takeIf { hasScore },
                                Fact(
                                    MR.strings.label_started,
                                    track.startDate?.let {
                                        dateFormat.format(it.toLocalDate(timeZone).toJavaLocalDate())
                                    },
                                ) { onStartDateEdit(item) }.takeIf { hasDates },
                                Fact(
                                    MR.strings.neiro_track_finished,
                                    track.finishDate?.let {
                                        dateFormat.format(it.toLocalDate(timeZone).toJavaLocalDate())
                                    },
                                ) { onEndDateEdit(item) }.takeIf { hasDates },
                            ),
                        )
                    }
                }
            }
        }
    }
}

/** The trackers of the series [mangaId] whose entry MangaBaka gave. */
@Composable
private fun matchedOf(mangaId: Long?): Set<Long> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val matched = remember(mangaId) {
        val trackings = context.metroGraph<AutoTrackingGraph>().seriesTrackings
        mangaId?.let { trackings.of(it, scope).matched.flowOn(Dispatchers.Default) } ?: emptyFlow()
    }
    return matched.collectAsStateWithLifecycle(emptySet()).value
}

/** A tracker the series isn't on yet. */
@Composable
private fun AddRow(tracker: Tracker, onClick: () -> Unit) = Row(
    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = HEAD),
    verticalAlignment = Alignment.CenterVertically,
) {
    TrackerLogo(tracker, LOGO, Modifier.clearAndSetSemantics {})
    Text(
        text = tracker.name,
        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        color = lookColors.ink,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        text = stringResource(MR.strings.action_add),
        color = lookColors.accent,
        style = MaterialTheme.typography.labelLarge,
    )
}

/** The entry's name on the tracker; a tap searches for another one, holding copies it. */
@Composable
private fun EntryTitle(track: Track, modifier: Modifier, onSearch: () -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .combinedClickable(
                role = Role.Button,
                onClickLabel = stringResource(MR.strings.action_search),
                onLongClickLabel = stringResource(MR.strings.action_copy_to_clipboard),
                onLongClick = { context.copyToClipboard(track.title, track.title) },
                onClick = onSearch,
            )
            .heightIn(min = 48.dp)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = track.title,
            modifier = Modifier.weight(1f, fill = false),
            color = lookColors.ink,
            style = appLook.fitted(MaterialTheme.typography.titleMedium, track.title),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (track.private) {
            Icon(
                MaterialSymbols.RoundedFilled.VisibilityOff,
                contentDescription = stringResource(MR.strings.tracked_privately),
                tint = lookColors.mid,
                modifier = Modifier.padding(start = 6.dp).size(16.dp),
            )
        }
    }
}

/** Something on the tracker's list; [value] is null while it isn't set there. */
private class Fact(val label: StringResource, val value: String?, val onClick: () -> Unit)

@Composable
private fun Facts(facts: List<Fact>) = Column(Modifier.padding(bottom = 8.dp)) {
    facts.chunked(ACROSS).forEach { row ->
        Row {
            row.forEach { FactCell(it, Modifier.weight(1f)) }
            repeat(ACROSS - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun FactCell(fact: Fact, modifier: Modifier) = Column(
    modifier
        .clickable(role = Role.Button, onClick = fact.onClick)
        .heightIn(min = 52.dp)
        .padding(top = 4.dp, end = 6.dp, bottom = 4.dp),
) {
    Text(
        text = fact.value ?: "–",
        modifier = if (fact.value == null) Modifier.clearAndSetSemantics {} else Modifier,
        color = if (fact.value == null) lookColors.mid else lookColors.ink,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Quiet(stringResource(fact.label), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun progress(track: Track): String {
    val read = track.lastChapterRead.toInt()
    if (track.totalChapters <= 0) return grouped(read)
    return stringResource(MR.strings.neiro_track_progress, read, track.totalChapters)
}

@Composable
internal fun TrackerLogo(
    tracker: Tracker,
    size: Dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val touch = if (onClick == null) {
        Modifier
    } else {
        Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = stringResource(MR.strings.action_open_in_browser),
            onLongClickLabel = stringResource(MR.strings.action_copy_link),
            onLongClick = onLongClick,
            onClick = onClick,
        )
    }
    Image(
        painter = painterResource(tracker.getLogo()),
        contentDescription = tracker.name,
        modifier = modifier.size(size).clip(lookCoverShape(or = MaterialTheme.shapes.small)).then(touch),
    )
}

private val LOGO = 32.dp
private val HEAD = 56.dp
private const val ACROSS = 3
