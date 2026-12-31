package neiro.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.discover.Suggestion
import neiro.discover.TryNextSeries
import neiro.discover.TryNextSeries.Reason
import neiro.look.AppLookParts
import neiro.look.LookIcon
import neiro.look.LookMenuBox
import neiro.look.LookMenuItem
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.lookColors
import neiro.look.lookIcon
import neiro.ui.keepHorizontalSwipes
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** What can be done with a series in Try next. */
@Immutable
internal class TryNextActions(
    val open: (TryNextSeries) -> Unit,
    val add: (Suggestion) -> Unit,
    val notForMe: (Suggestion) -> Unit,
    /** Takes one of the user's own off Home. */
    val hide: (TryNextSeries) -> Unit,
)

/**
 * Suggestions and the user's own series that wait, each with why it's there. A tap opens one under the row. A phone gives
 * the width of a [cover]: there a cover has only its name, and the tray says why, in the room of [TryNextRoom].
 */
@Composable
internal fun TryNextRow(row: List<TryNextSeries>, tray: TryNextTray, actions: TryNextActions, cover: Dp? = null) {
    val look = appLook
    SectionTitle(stringResource(MR.strings.neiro_try_next), top = if (cover == null) 12.dp else 4.dp)
    val state = rememberLazyListState()
    val shown = tray.listed(row)
    StaysAtStart(state, shown)
    LazyRow(
        modifier = Modifier
            .keepHorizontalSwipes(state)
            .padding(top = if (cover == null) 4.dp else 0.dp)
            .onGloballyPositioned { tray.rowFoot = tray.footOf(it) },
        state = state,
        contentPadding = PaddingValues(look.margin, 0.dp, look.margin, if (cover == null) 0.dp else NAME_FOOT),
        horizontalArrangement = Arrangement.spacedBy(look.gap),
    ) {
        items(shown, key = { it.mangaId }) {
            TryNextCover(it, tray, actions, cover ?: TRY_NEXT_COVER, Modifier.animateItem(), hasReason = cover == null)
        }
    }
    val openId = tray.shown?.series?.mangaId ?: return
    val middle: Density.() -> Float = { state.middleOf(openId, tray.index, look.margin.toPx()) }
    TryNextTrayPanel(tray, middle, actions, saysWhy = cover != null)
}

/** While [list] is at its start it stays there as its [items] change: by itself it would keep to the one that was first. */
@Composable
fun StaysAtStart(list: LazyListState, items: Any) = DisposableEffect(list, items) {
    val _ = list.staysAtStart()
    onDispose {}
}

// True when it is at its start. It may be somewhere else before it is laid out

internal fun LazyListState.staysAtStart(): Boolean =
    (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0).also { if (it) requestScrollToItem(0) }

internal fun LazyGridState.staysAtStart(): Boolean =
    (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0).also { if (it) requestScrollToItem(0) }

/** What a phone's [TryNextRow] takes besides its covers. */
@Composable
internal fun TryNextRoom(modifier: Modifier) = Column(modifier) {
    SectionTitle(stringResource(MR.strings.neiro_try_next), top = 4.dp)
    ShortName("", Modifier.padding(bottom = NAME_FOOT))
}

/** As [TryNextRow], all of them at once on a page [width] wide. A tap opens one under its row. */
@Composable
internal fun TryNextWall(all: List<TryNextSeries>, width: Dp, tray: TryNextTray, actions: TryNextActions) {
    val look = appLook
    SectionTitle(stringResource(MR.strings.neiro_try_next))
    val step = tryNextWidth(width, look) + look.gap
    val columns = wallColumns(width, look)
    val openId = tray.shown?.series?.mangaId
    val rows = tray.listed(all).chunked(columns)
    val openRow = rows.indexOfFirst { row -> row.any { it.mangaId == openId } }
    rows.forEachIndexed { at, row ->
        val open = row.indexOfFirst { it.mangaId == openId }
        val under = if (openRow in 0..<at) Modifier.graphicsLayer { translationY = -tray.unopened } else Modifier
        Row(
            modifier = under
                .padding(start = look.margin, end = look.margin, top = 4.dp, bottom = 8.dp)
                .onGloballyPositioned { if (open >= 0) tray.rowFoot = tray.footOf(it) },
            horizontalArrangement = Arrangement.spacedBy(look.gap),
        ) {
            row.forEach { key(it.mangaId) { TryNextCover(it, tray, actions, step - look.gap, hasReason = true) } }
        }
        if (open >= 0) {
            TryNextTrayPanel(tray, { (look.margin + step * open + (step - look.gap) / 2).toPx() }, actions)
        }
    }
}

private fun wallColumns(width: Dp, look: AppLookParts): Int =
    ((width - look.margin * 2 + look.gap) / (TRY_NEXT_COVER + look.gap)).toInt().coerceAtLeast(3)

/** How wide the wall's covers are on a page [width] wide. */
internal fun tryNextWidth(width: Dp, look: AppLookParts): Dp =
    (width - look.margin * 2 + look.gap) / wallColumns(width, look) - look.gap

@Composable
internal fun SectionTitle(title: String, top: Dp = 12.dp) {
    val look = appLook
    Text(
        text = title,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = look.margin, end = look.margin, top = top)
            .heightIn(min = 40.dp)
            .wrapContentHeight()
            .semantics { heading() },
        style = look.fitted(MaterialTheme.typography.titleLarge, title),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun TryNextCover(
    series: TryNextSeries,
    tray: TryNextTray,
    actions: TryNextActions,
    width: Dp,
    modifier: Modifier = Modifier,
    /** Whether that stands under its name. */
    hasReason: Boolean,
) {
    val look = appLook
    val type = MaterialTheme.typography
    val reason = reasonText(series.reason)
    val label = stringResource(if (tray.toPage) MR.strings.neiro_live_series_page else MR.strings.neiro_tray_open)
    LookMenuBox(menuOf(series, actions), modifier) { openMenu ->
        Column(
            Modifier
                .width(width)
                .semantics { selected = series.mangaId == tray.openId }
                .seriesClick("${series.title}, $reason", label, openMenu) { tray.tap(series) }
                // Said above
                .clearAndSetSemantics {},
        ) {
            look.cover(series.cover, series.title, Modifier.fillMaxWidth())
            if (!hasReason) return@Column ShortName(series.title)
            Text(
                text = series.title,
                modifier = Modifier.padding(top = 6.dp),
                style = look.fitted(type.titleSmall, series.title),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = reason,
                color = lookColors.mid,
                style = look.fitted(type.bodySmall, reason),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The name of a series under its cover, as high with every one. */
@Composable
private fun ShortName(title: String, modifier: Modifier = Modifier) {
    val type = MaterialTheme.typography
    Text(
        text = title,
        modifier = modifier.padding(top = 6.dp),
        style = appLook.fitted(type.bodySmall.copy(fontWeight = type.titleSmall.fontWeight), title),
        minLines = 2,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun menuOf(series: TryNextSeries, actions: TryNextActions): List<LookMenuItem> {
    val add = lookIcon(LookIcon.FAVOURITE, MaterialSymbols.Rounded.Favorite)
    val open = LookMenuItem(MR.strings.action_show_manga, MaterialSymbols.Rounded.Book) { actions.open(series) }
    val hidden = MaterialSymbols.RoundedFilled.VisibilityOff
    return when (val reason = series.reason) {
        is Reason.Like -> listOf(
            open,
            LookMenuItem(MR.strings.action_add, add) { actions.add(reason.suggestion) },
            LookMenuItem(MR.strings.neiro_try_next_not_for_me, hidden) { actions.notForMe(reason.suggestion) },
        )

        else -> listOf(open, LookMenuItem(MR.strings.neiro_home_hide, hidden) { actions.hide(series) })
    }
}

@Composable
internal fun reasonText(reason: Reason): String = when (reason) {
    is Reason.Like -> {
        val (first, others) = reason.suggestion.reasons.let { it.first().title to it.size - 1 }
        if (others == 0) {
            stringResource(MR.strings.neiro_try_next_like, first)
        } else {
            stringResource(MR.strings.neiro_try_next_like_more, first, others)
        }
    }

    is Reason.NotStarted -> stringResource(
        MR.strings.neiro_try_next_yours,
        pluralStringResource(MR.plurals.manga_num_chapters, reason.chapters, grouped(reason.chapters)),
    )

    is Reason.Stopped -> reason.number?.let {
        stringResource(MR.strings.neiro_try_next_stopped_at, formatChapterNumber(it))
    } ?: stringResource(MR.strings.neiro_try_next_stopped)
}

internal val TRY_NEXT_COVER = 112.dp

private val NAME_FOOT = 6.dp

/** Its heading, down to the covers. */
internal val TRY_NEXT_TITLE = 56.dp

/** What its heading and two rows of the wall take on the screen, with two or three lines under the covers. */
internal val TRY_NEXT_TWO_ROWS = TRY_NEXT_TITLE + (TRY_NEXT_COVER / RowSizes.COVER + 76.dp) * 2
