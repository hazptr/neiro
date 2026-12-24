package neiro.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.discover.Suggestion
import neiro.discover.TryNextSeries
import neiro.discover.TryNextSeries.Reason
import neiro.look.LookIcon
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookIcon
import neiro.ui.keepHorizontalSwipes
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

/** What can be done with a series in Try next. */
@Immutable
internal class TryNextActions(
    val open: (TryNextSeries) -> Unit,
    val add: (Suggestion) -> Unit,
    val notForMe: (Suggestion) -> Unit,
    /** Takes one of the user's own off Home. */
    val hide: (TryNextSeries) -> Unit,
)

/** Suggestions and the user's own series that wait, each with why it's there. A tap opens one under the row. */
@Composable
internal fun TryNextRow(row: List<TryNextSeries>, tray: TryNextTray, actions: TryNextActions) {
    val look = appLook
    val type = MaterialTheme.typography
    val title = stringResource(MR.strings.neiro_try_next)
    Text(
        text = title,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = look.margin, end = look.margin, top = 12.dp)
            .heightIn(min = 40.dp)
            .wrapContentHeight()
            .semantics { heading() },
        style = look.fitted(type.titleLarge, title),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    val label = stringResource(MR.strings.neiro_tray_open)
    val state = rememberLazyListState()
    val shown = tray.listed(row)
    remember(shown) {
        // At its start it stays there, whatever comes in front
        val isAtStart = Snapshot.withoutReadObservation { !state.canScrollBackward }
        if (isAtStart) state.requestScrollToItem(0)
    }
    LazyRow(
        modifier = Modifier.keepHorizontalSwipes(state).padding(top = 4.dp).onPlaced {
            tray.rowFoot = it.positionInParent().y.roundToInt() + it.size.height
        },
        state = state,
        contentPadding = PaddingValues(horizontal = look.margin),
        horizontalArrangement = Arrangement.spacedBy(look.gap),
    ) {
        items(shown, key = { it.mangaId }) { series ->
            val reason = reasonText(series.reason)
            HomeMenuBox(menuOf(series, actions), Modifier.animateItem()) { openMenu ->
                Column(
                    Modifier
                        .width(COVER)
                        .semantics { selected = series.mangaId == tray.openId }
                        .seriesClick("${series.title}, $reason", label, openMenu) { tray.tap(series) },
                ) {
                    look.cover(series.cover, series.title, Modifier.fillMaxWidth())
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
    }
    TryNextTrayPanel(tray, state, actions)
}

@Composable
private fun menuOf(series: TryNextSeries, actions: TryNextActions): List<HomeMenuItem> {
    val add = lookIcon(LookIcon.FAVOURITE, MaterialSymbols.Rounded.Favorite)
    val open = HomeMenuItem(MR.strings.action_show_manga, MaterialSymbols.Rounded.Book) { actions.open(series) }
    val hidden = MaterialSymbols.RoundedFilled.VisibilityOff
    return when (val reason = series.reason) {
        is Reason.Like -> listOf(
            open,
            HomeMenuItem(MR.strings.action_add, add) { actions.add(reason.suggestion) },
            HomeMenuItem(MR.strings.neiro_try_next_not_for_me, hidden) { actions.notForMe(reason.suggestion) },
        )
        else -> listOf(open, HomeMenuItem(MR.strings.neiro_home_hide, hidden) { actions.hide(series) })
    }
}

@Composable
private fun reasonText(reason: Reason): String = when (reason) {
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
        pluralStringResource(MR.plurals.manga_num_chapters, reason.chapters, reason.chapters),
    )
    is Reason.Stopped -> reason.number?.let {
        stringResource(MR.strings.neiro_try_next_stopped_at, formatChapterNumber(it))
    } ?: stringResource(MR.strings.neiro_try_next_stopped)
}

private val COVER = 112.dp

/** What the row takes on the screen: its heading, the covers and two or three lines under them. */
internal val TRY_NEXT_HEIGHT = 56.dp + COVER * 1.5f + 64.dp
