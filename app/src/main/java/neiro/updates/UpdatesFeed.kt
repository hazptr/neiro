package neiro.updates

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import eu.kanade.tachiyomi.ui.updates.UpdatesViewModel
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.LibraryBooks
import mihon.icons.materialsymbols.roundedfilled.Bookmark
import mihon.icons.materialsymbols.roundedfilled.Circle
import neiro.chapters.ScrollingChipRow
import neiro.chapters.SheetChip
import neiro.chapters.ShowChip
import neiro.ui.keepHorizontalSwipes
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.collectAsState
import neiro.browse.SectionHeader as DayHeader

/** What the Updates tab's rows do; the same callbacks as Mihon's list. */
class UpdatesFeedActions(
    val openSeries: (UpdatesItem) -> Unit,
    val openChapter: (UpdatesItem) -> Unit,
    val download: (List<UpdatesItem>, ChapterDownloadAction) -> Unit,
    /** Selects or deselects a chapter; from a long press also those between it and the others selected. */
    val select: (UpdatesItem, Boolean, Boolean) -> Unit,
)

/**
 * The Updates tab's content in place of Mihon's list: the chips, the library update's status, then a card per series
 * and day, which opens to its chapters when it has several. Returns true: it draws everything.
 */
@Composable
fun updatesFeed(
    state: UpdatesViewModel.State,
    lastUpdated: Long,
    contentPadding: PaddingValues,
    actions: UpdatesFeedActions,
): Boolean {
    val bySeries by remember { updatesGraph().updateGrouping.bySeries }.collectAsState()
    val days = remember(state.items, bySeries) { UpdateDay.of(state.items, bySeries) }
    var opened by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    FastScrollLazyColumn(contentPadding = contentPadding) {
        item(key = "chips", contentType = "chips") { FeedChips(enabled = !state.selectionMode) }
        item(key = "status", contentType = "status") { UpdatesHeader(lastUpdated) }
        if (days.isEmpty()) {
            item(key = "empty") {
                EmptyScreen(
                    stringRes = if (state.hasActiveFilters) {
                        MR.strings.error_no_match
                    } else {
                        MR.strings.information_no_recent
                    },
                    modifier = Modifier.fillParentMaxHeight(0.7f),
                )
            }
        }
        days.forEach { day ->
            item(key = "day-${day.date}", contentType = "day") {
                DayHeader(relativeDateText(day.date), Modifier.animateItem())
            }
            day.cards.forEach { card ->
                if (card.items.size == 1) {
                    val item = card.newest
                    item(
                        key = if (bySeries) card.key else "chapter-${item.update.chapterId}",
                        contentType = "card",
                    ) {
                        SingleCard(item, state.selectionMode, actions, Modifier.animateItem())
                    }
                } else {
                    val open = card.key in opened
                    item(key = card.key, contentType = "card") {
                        SeriesCard(
                            card = card,
                            open = open,
                            onToggle = {
                                opened = ArrayList(if (open) opened - card.key else opened + card.key)
                            },
                            selectionMode = state.selectionMode,
                            actions = actions,
                            modifier = Modifier.animateItem(),
                        )
                    }
                    if (open) {
                        card.items.forEachIndexed { index, item ->
                            item(key = "chapter-${item.update.chapterId}", contentType = "chapter") {
                                ChapterRow(
                                    item = item,
                                    last = index == card.items.lastIndex,
                                    selectionMode = state.selectionMode,
                                    actions = actions,
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    return true
}

/** Grouping, and Mihon's filters that go by a tap; the others stay in its filter sheet. */
@Composable
private fun FeedChips(enabled: Boolean) {
    val graph = remember { updatesGraph() }
    val grouping = graph.updateGrouping.bySeries
    val filters = graph.updatesPreferences
    val bySeries by grouping.collectAsState()
    ScrollingChipRow(modifier = Modifier.fillMaxWidth().keepHorizontalSwipes(), contentPadding = 16.dp) {
        SheetChip(
            label = stringResource(MR.strings.neiro_updates_by_series),
            selected = bySeries,
            role = Role.Switch,
            icon = MaterialSymbols.Rounded.LibraryBooks,
            alwaysShowIcon = true,
            enabled = enabled,
            onClick = { grouping.set(!bySeries) },
            modifier = Modifier.semantics { toggleableState = ToggleableState(bySeries) },
        )
        listOf(
            MR.strings.action_filter_unread to filters.filterUnread,
            MR.strings.label_downloaded to filters.filterDownloaded,
            MR.strings.label_started to filters.filterStarted,
            MR.strings.action_filter_bookmarked to filters.filterBookmarked,
        ).forEach { (label, preference) ->
            val filter by preference.collectAsState()
            ShowChip(label, filter, onClick = { preference.set(it) }, enabled = enabled)
        }
    }
}

/** A series' only new chapter of the day: a tap reads it. */
@Composable
private fun SingleCard(
    item: UpdatesItem,
    selectionMode: Boolean,
    actions: UpdatesFeedActions,
    modifier: Modifier = Modifier,
) {
    CardRow(
        item = item,
        dimmed = item.update.read,
        selected = item.selected,
        open = false,
        onClick = {
            if (selectionMode) actions.select(item, !item.selected, false) else actions.openChapter(item)
        },
        onLongClick = { actions.select(item, !item.selected, true) },
        onClickCover = { actions.openSeries(item) }.takeIf { !selectionMode },
        modifier = modifier,
        line = { ChapterLine(item) },
    ) {
        DownloadButton(item, selectionMode, actions)
    }
}

/** A series' new chapters of the day: a tap opens the card to them, or selects them all. */
@Composable
private fun SeriesCard(
    card: UpdateCardItems,
    open: Boolean,
    onToggle: () -> Unit,
    selectionMode: Boolean,
    actions: UpdatesFeedActions,
    modifier: Modifier = Modifier,
) {
    val count = card.items.size
    val all = card.selected == count
    CardRow(
        item = card.newest,
        dimmed = !card.unread,
        selected = all,
        open = open,
        onClick = {
            if (selectionMode) card.items.forEach { actions.select(it, !all, false) } else onToggle()
        },
        onLongClick = {
            if (all) {
                card.items.forEach { actions.select(it, false, false) }
            } else {
                // Selecting both ends takes what is between them
                actions.select(card.items.first(), true, true)
                actions.select(card.items.last(), true, true)
            }
        },
        onClickCover = { actions.openSeries(card.newest) }.takeIf { !selectionMode },
        modifier = modifier.semantics {
            if (open) {
                collapse { onToggle().let { true } }
            } else {
                expand { onToggle().let { true } }
            }
        },
        line = {
            if (card.unread) UnreadDot()
            Text(
                text = if (card.selected > 0) {
                    stringResource(MR.strings.neiro_updates_progress, card.selected, count)
                } else {
                    pluralStringResource(MR.plurals.manga_num_chapters, count, count)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        },
    ) {
        IconButton(onClick = onToggle) {
            Icon(
                imageVector = if (open) {
                    MaterialSymbols.Rounded.KeyboardArrowUp
                } else {
                    MaterialSymbols.Rounded.KeyboardArrowDown
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The card's part with the series: its cover, title and [line], and [trailing] at the end. */
@Composable
private fun CardRow(
    item: UpdatesItem,
    dimmed: Boolean,
    selected: Boolean,
    open: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onClickCover: (() -> Unit)?,
    modifier: Modifier = Modifier,
    line: @Composable RowScope.() -> Unit,
    trailing: @Composable () -> Unit,
) {
    CardPart(top = true, bottom = !open, selected = selected, onClick, onLongClick, modifier) {
        MangaCover.Book(
            data = item.update.coverData,
            onClick = onClickCover,
            modifier = Modifier.padding(8.dp).height(CoverHeight).alpha(if (dimmed) DISABLED_ALPHA else 1f),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp)
                .alpha(if (dimmed) DISABLED_ALPHA else 1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.update.mangaTitle,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) { line() }
        }
        trailing()
    }
}

/** A chapter of an open card, its text under the series' title. */
@Composable
private fun ChapterRow(
    item: UpdatesItem,
    last: Boolean,
    selectionMode: Boolean,
    actions: UpdatesFeedActions,
    modifier: Modifier = Modifier,
) {
    CardPart(
        top = false,
        bottom = last,
        selected = item.selected,
        onClick = { if (selectionMode) actions.select(item, !item.selected, false) else actions.openChapter(item) },
        onLongClick = { actions.select(item, !item.selected, true) },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(start = ChapterStart)
                .alpha(if (item.update.read) DISABLED_ALPHA else 1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChapterLine(item)
        }
        DownloadButton(item, selectionMode, actions)
    }
}

/** A part of a card, which the parts of an open one make up together; [top] and [bottom]: it has those corners. */
@Composable
private fun CardPart(
    top: Boolean,
    bottom: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val topRadius = if (top) CardRadius else 0.dp
    val bottomRadius = if (bottom) CardRadius else 0.dp
    Surface(
        shape = RoundedCornerShape(topRadius, topRadius, bottomRadius, bottomRadius),
        color = if (selected) {
            // As Mihon's selected rows
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.22f)
                .compositeOver(MaterialTheme.colorScheme.surfaceContainer)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = if (bottom) 8.dp else 0.dp),
    ) {
        Row(
            modifier = Modifier
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        onLongClick()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                )
                .heightIn(min = 48.dp)
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** A chapter's name with its unread dot, bookmark and how far it was read. */
@Composable
private fun RowScope.ChapterLine(item: UpdatesItem) {
    val update = item.update
    if (!update.read) UnreadDot()
    if (update.bookmark) {
        Icon(
            imageVector = MaterialSymbols.RoundedFilled.Bookmark,
            contentDescription = stringResource(MR.strings.action_filter_bookmarked),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 4.dp).size(14.dp),
        )
    }
    Text(
        text = update.chapterName,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false),
    )
    if (!update.read && update.lastPageRead > 0) {
        Text(
            text = " · " + stringResource(MR.strings.chapter_progress, update.lastPageRead + 1),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun UnreadDot() {
    Icon(
        imageVector = MaterialSymbols.RoundedFilled.Circle,
        contentDescription = stringResource(MR.strings.unread),
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(end = 6.dp).size(8.dp),
    )
}

@Composable
private fun DownloadButton(item: UpdatesItem, selectionMode: Boolean, actions: UpdatesFeedActions) {
    ChapterDownloadIndicator(
        enabled = !selectionMode,
        downloadStateProvider = item.downloadStateProvider,
        downloadProgressProvider = item.downloadProgressProvider,
        onClick = { actions.download(listOf(item), it) },
    )
}

private val CardRadius = 16.dp

private val CoverHeight = 56.dp

/** Under the title: the cover, two thirds as wide as high, with its padding. */
private val ChapterStart = 8.dp + CoverHeight * 2 / 3 + 8.dp + 4.dp
