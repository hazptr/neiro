package neiro.tray

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.components.DownloadDropdownMenu
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.util.system.animatorDurationScale
import neiro.home.HomeChoice
import neiro.home.KeptPicture
import neiro.home.LoadedPicture
import neiro.live.PlacePage
import neiro.live.SeriesPlace
import neiro.live.isSold
import neiro.look.TraySpots
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.grouped
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookMotion
import neiro.place.SeriesStand
import neiro.preview.appLocale
import neiro.preview.firstOf
import neiro.preview.nextDay
import neiro.preview.scoreText
import neiro.preview.statusText
import neiro.preview.translatedFrom
import neiro.story.Quiet
import neiro.story.Word
import neiro.story.plainDescription
import neiro.story.readButton
import neiro.ui.RefreshLineIndicator
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt
import kotlin.time.Clock

/** What is known of a series before its [SeriesPlace] is: [read] of its [total] chapters, its source's [language]. */
@Immutable
class TraySeries(
    val manga: Manga,
    val read: Int,
    val total: Int,
    val lastRead: Long?,
    val language: String,
    /** Whether it is read page by page: of a long strip no page shows. */
    val isPaged: Boolean,
) {

    /** Where it likely stands, for the few frames until that is known. */
    internal val guess: SeriesStand.Kind
        get() = when {
            total == 0 -> SeriesStand.Kind.EMPTY
            read == 0 && lastRead == null -> SeriesStand.Kind.NOT_STARTED
            read < total -> SeriesStand.Kind.MIDDLE
            manga.status in HomeChoice.FINISHED -> SeriesStand.Kind.FINISHED
            else -> SeriesStand.Kind.UP_TO_DATE
        }

    internal val isStarted: Boolean
        get() = guess != SeriesStand.Kind.NOT_STARTED && guess != SeriesStand.Kind.EMPTY

    /** Whether its tray shows the page it is at; without one it is as low as what it says. */
    internal val hasPage: Boolean
        get() = isPaged && isStarted

    /** What it is about, else its tags. */
    internal val about: String? =
        plainDescription(manga.description).ifEmpty { null } ?: manga.genre?.dotted()?.ifEmpty { null }
}

/** What can be done from a tray besides reading; those left out aren't offered. */
class TrayActions(
    val onOpenSeries: () -> Unit,
    val onDownload: ((DownloadAction) -> Unit)? = null,
    val onAdd: (() -> Unit)? = null,
    val onNotForMe: (() -> Unit)? = null,
)

/**
 * What a tray that asks, [height] high with [gap] after it, takes and shows while it is open by [share]: whole from the start, and
 * as much of it in sight as it is open. It grows out of the row over it. Without a [height] it is as high as it needs to
 * be, and says so in [onHeight].
 */
@Composable
internal fun Modifier.opening(height: Dp?, gap: Dp, onHeight: (Int) -> Unit = {}, share: () -> Float): Modifier {
    val reach = appLook.trayReach
    val whole = remember { intArrayOf(0) }
    return layout { measurable, constraints ->
        val full = height?.roundToPx()
        val placeable = measurable.measure(
            constraints.copy(minHeight = full ?: 0, maxHeight = full ?: Constraints.Infinity),
        )
        whole[0] = placeable.height + gap.roundToPx()
        onHeight(whole[0])
        layout(placeable.width, (whole[0] * share()).roundToInt()) { placeable.place(0, 0) }
    }.drawWithContent {
        val open = share()
        clipRect(top = -reach.toPx() * open, bottom = whole[0] * open) {
            this@drawWithContent.drawContent()
        }
    }
}

/**
 * A series opened under its cover, whose middle is at [cover], in pixels from the start: its page, and reading on. One
 * not started or read as a long strip has no page there: what is over the button is all there is.
 * [details] is of one that isn't in the library; [reason] is why it is there, the first thing said. It is open by [share].
 */
@Composable
internal fun TrayPanel(
    series: TraySeries,
    place: SeriesPlace,
    sizes: TraySizes,
    cover: Density.() -> Float,
    actions: TrayActions,
    modifier: Modifier = Modifier,
    details: TrayDetails? = null,
    reason: String? = null,
    share: () -> Float = { 1f },
) {
    val look = appLook
    val context = LocalContext.current
    val stand = place.stand
    val kind = stand?.kind ?: series.guess
    val onRead = { place.read(context) }
    val button = stand?.let { readButton(it, series.manga.asMangaCover(), onClick = onRead) }
    val hasButton = button != null
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var buttonAt by remember { mutableFloatStateOf(0f) }
    val name = series.manga.title
    val height = sizes.of(series, isAskedFor = details != null, saysWhy = reason != null)
    val guess = series.guess
    // Until it is known there likely is one, at the foot
    val hasFoot = stand == null && guess != SeriesStand.Kind.EMPTY && guess != SeriesStand.Kind.UP_TO_DATE
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .then(
                look.trayEdge {
                    val foot = if (hasFoot) (height - TRAY_PAD - TRAY_BUTTON / 2).toPx() else null
                    TraySpots(cover(), buttonAt.takeIf { hasButton && it > 0f } ?: foot, share())
                },
            )
            // The line is drawn over and over, what stands here once
            .graphicsLayer {}
            .onPlaced { root = it }
            .semantics { paneTitle = name }
            .padding(horizontal = look.margin, vertical = TRAY_PAD),
        horizontalArrangement = Arrangement.spacedBy(TRAY_PAD),
    ) {
        if (series.hasPage) {
            // Never the page of the series before in the same tray
            key(place) { TrayPicture(place, onRead, Modifier.width(sizes.picture).fillMaxHeight()) }
        }
        val isAsking = details?.state == TrayDetails.State.Asking
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Name(name, actions.onOpenSeries)
            Column(Modifier.weight(1f)) {
                if (series.hasPage) {
                    Standing(series, kind, actions, reason)
                } else {
                    reason?.let { Quiet(it) }
                    InShort(series, kind, details, actions.onOpenSeries)
                }
            }
            val onDownload = actions.onDownload.takeIf { !series.hasPage && kind == SeriesStand.Kind.MIDDLE }
            if (!series.hasPage && button == null && actions.onAdd == null && !isAsking) return@Column
            Row(Modifier.heightIn(min = TRAY_BUTTON), verticalAlignment = Alignment.CenterVertically) {
                onDownload?.let { Box(Modifier.offset(x = (-12).dp)) { DownloadWord(it) } }
                actions.onAdd?.let { Word(stringResource(MR.strings.action_add), it, Modifier.offset(x = (-12).dp)) }
                actions.onNotForMe?.let {
                    Word(stringResource(MR.strings.neiro_try_next_not_for_me), it, Modifier.offset(x = (-12).dp))
                }
                if (button != null) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        look.trayButton(
                            button,
                            Modifier.widthIn(max = MOST_BUTTON).onPlaced {
                                val at = root?.takeIf(LayoutCoordinates::isAttached)?.localPositionOf(it)
                                    ?: return@onPlaced
                                buttonAt = at.y + it.size.height / 2f
                            },
                        )
                    }
                } else if (isAsking) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        WorkLine(Modifier.width(96.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Name(name: String, onClick: () -> Unit) {
    val shown = "$name ›"
    val style = appLook.fitted(MaterialTheme.typography.titleLarge, shown)
    Text(
        text = shown,
        style = style,
        autoSize = TextAutoSize.StepBased(style.fontSize * 0.7f, style.fontSize, 1.sp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(MR.strings.neiro_live_series_page), onClick = onClick)
            .semantics {
                contentDescription = name
                heading()
            },
    )
}

/** How far it is read, and what else to do with it. */
@Composable
private fun ColumnScope.Standing(
    series: TraySeries,
    kind: SeriesStand.Kind,
    actions: TrayActions,
    reason: String?,
) {
    val isMiddle = kind == SeriesStand.Kind.MIDDLE
    val read = stringResource(MR.strings.neiro_read_of, series.read, series.total)
    val last = series.lastRead?.takeIf { isMiddle }?.let { relativeTimeSpanString(it) }
    // Two lines either way: there is no room for a third
    Quiet(reason ?: read, Modifier.padding(top = 2.dp))
    if (reason != null) {
        Quiet(listOfNotNull(read, last).dotted())
    } else if (last != null) {
        Quiet(stringResource(MR.strings.neiro_tray_last_read, last))
    }
    if (isMiddle) {
        // Its text in line with what is over it
        Row(Modifier.offset(x = (-12).dp)) {
            ChaptersWord(actions.onOpenSeries)
            actions.onDownload?.let { DownloadWord(it) }
        }
        return
    }
    val isFinished = kind == SeriesStand.Kind.FINISHED
    val state = stringResource(if (isFinished) MR.strings.neiro_tray_finished else MR.strings.neiro_story_up_to_date)
    Text(state, Modifier.padding(top = 10.dp), style = appLook.fitted(MaterialTheme.typography.titleMedium, state))
    series.manga.expectedNextUpdate?.takeIf {
        !isFinished
    }?.let { nextDay(it.toEpochMilliseconds(), appLocale()) }?.let {
        Quiet(stringResource(MR.strings.neiro_story_next_around, it))
    }
    Box(Modifier.offset(x = (-12).dp)) { ChaptersWord(actions.onOpenSeries) }
}

/** Without a page: where it stands and what it is about, from edge to edge. */
@Composable
private fun ColumnScope.InShort(
    series: TraySeries,
    kind: SeriesStand.Kind,
    details: TrayDetails?,
    onOpenSeries: () -> Unit,
) {
    val facts = if (series.isStarted) startedFacts(series, kind) else newFacts(series, kind, details)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Quiet(facts.dotted(), Modifier.weight(1f))
        // The line keeps its height; the word is as large to the touch as elsewhere
        Box(Modifier.height(0.dp).wrapContentHeight(unbounded = true).offset(x = 12.dp)) {
            if (details?.state is TrayDetails.State.Failed) {
                Word(stringResource(MR.strings.action_retry), details::load)
            } else {
                ChaptersWord(onOpenSeries)
            }
        }
    }
    val text = series.about ?: return
    Text(
        text = text,
        style = appLook.fitted(MaterialTheme.typography.bodyMedium, text),
        maxLines = TraySizes.linesOf(series),
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = LOW_GAP).weight(1f, fill = false),
    )
}

@Composable
private fun startedFacts(series: TraySeries, kind: SeriesStand.Kind): List<String> = listOfNotNull(
    stringResource(MR.strings.neiro_read_of, series.read, series.total),
    when (kind) {
        SeriesStand.Kind.FINISHED -> stringResource(MR.strings.neiro_tray_finished)
        SeriesStand.Kind.UP_TO_DATE -> stringResource(MR.strings.neiro_story_up_to_date)
        else -> series.lastRead?.let { relativeTimeSpanString(it) }
    },
    series.manga.expectedNextUpdate?.takeIf { kind == SeriesStand.Kind.UP_TO_DATE }
        ?.let { nextDay(it.toEpochMilliseconds(), appLocale()) }
        ?.let { stringResource(MR.strings.neiro_story_next_around, it) },
)

@Composable
private fun newFacts(series: TraySeries, kind: SeriesStand.Kind, details: TrayDetails?): List<String> {
    val manga = series.manga
    val state = details?.state
    val chapters = when {
        state is TrayDetails.State.Failed ->
            stringResource(if (state.offline) MR.strings.neiro_story_offline else MR.strings.neiro_live_failed)
        kind != SeriesStand.Kind.EMPTY ->
            pluralStringResource(MR.plurals.manga_num_chapters, series.total, grouped(series.total))
        state == TrayDetails.State.Asking -> null
        else -> stringResource(MR.strings.neiro_live_no_chapters)
    }
    return listOfNotNull(
        stringResource(MR.strings.in_library).takeIf { manga.favorite && details != null },
        chapters,
        statusText(manga.status),
        scoreText(manga),
        translatedFrom(manga, series.language),
        manga.author?.let(::firstOf),
    )
}

/** To the series' page, where its chapters are. */
@Composable
private fun ChaptersWord(onClick: () -> Unit) =
    Word(stringResource(MR.strings.chapters) + " ›", onClick, color = lookColors.accent)

@Composable
private fun DownloadWord(onDownload: (DownloadAction) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        Word(stringResource(MR.strings.manga_download), { isOpen = true })
        DownloadDropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }, onDownloadClicked = onDownload)
    }
}

/** The page the series is at; what is in its way stands in its place, so nothing beside it moves. */
@Composable
private fun TrayPicture(place: SeriesPlace, onRead: () -> Unit, modifier: Modifier) {
    val page = place.page
    val click = when {
        page is PlacePage.None || page == PlacePage.Ask || place.stand?.isMissing == true -> Modifier
        else -> Modifier.clickable(
            onClickLabel = stringResource(MR.strings.neiro_home_continue),
            role = Role.Button,
            onClick = onRead,
        )
    }
    Box(
        modifier
            .clip(lookCoverShape(MaterialTheme.shapes.small))
            .background(lookColors.ink.copy(alpha = 0.08f))
            .then(click),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            page.takeIf { it is PlacePage.Kept || it is PlacePage.Live },
            animationSpec = lookMotion.goes,
            label = "trayPage",
        ) {
            when (it) {
                is PlacePage.Kept -> KeptPicture(it.image, it.crop, Modifier.fillMaxSize())
                is PlacePage.Live -> LoadedPicture(it.image, Modifier.fillMaxSize())
                else -> Spacer(Modifier.fillMaxSize())
            }
        }
        when (page) {
            is PlacePage.Loading -> if (page.asking) {
                WorkLine(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            }
            PlacePage.Ask -> Word(stringResource(MR.strings.neiro_story_show_page), { place.load(asked = true) })
            is PlacePage.None -> NoPage(place, page)
            else -> Unit
        }
    }
}

@Composable
private fun NoPage(
    place: SeriesPlace,
    page: PlacePage.None,
) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val isLocked = place.stand?.chapter?.isSold(Clock.System.now()) == true
    val message = when {
        page.offline -> MR.strings.neiro_story_offline
        isLocked -> MR.strings.neiro_view_locked
        page.error != null -> MR.strings.neiro_live_failed
        else -> return@Column
    }
    Quiet(stringResource(message))
    Word(stringResource(MR.strings.action_retry), { place.load(asked = true) })
}

/** The source is being asked. */
@Composable
internal fun WorkLine(modifier: Modifier) {
    val context = LocalContext.current
    RefreshLineIndicator(reducedMotion = remember { context.animatorDurationScale == 0f }, modifier)
}

private val MOST_BUTTON = 400.dp
