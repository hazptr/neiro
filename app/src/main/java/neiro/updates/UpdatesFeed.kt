package neiro.updates

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import eu.kanade.tachiyomi.ui.updates.UpdatesViewModel
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.LibraryBooks
import mihon.icons.materialsymbols.roundedfilled.Bookmark
import neiro.chapters.ScrollingChipRow
import neiro.chapters.SheetChip
import neiro.chapters.ShowChip
import neiro.look.CoverRow
import neiro.look.UnderCoverRow
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.unreadDot
import neiro.scroll.updateLabels
import neiro.ui.keepHorizontalSwipes
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.collectAsState
import neiro.look.SectionHeader as DayHeader

/** What the Updates tab's rows do; the same callbacks as Mihon's list. */
class UpdatesFeedActions(
    val openSeries: (UpdatesItem) -> Unit,
    val openChapter: (UpdatesItem) -> Unit,
    val download: (List<UpdatesItem>, ChapterDownloadAction) -> Unit,
    /** Selects or deselects a chapter; from a long press also those between it and the others selected. */
    val select: (UpdatesItem, Boolean, Boolean) -> Unit,
) {
    /** A long press on all of [items]: the first as a held row, the others each by itself. */
    internal fun selectAll(items: List<UpdatesItem>) {
        select(items.first(), true, true)
        items.drop(1).forEach { select(it, true, false) }
    }
}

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
    FastScrollLazyColumn(contentPadding = contentPadding, labels = updateLabels(days)) {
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
                DayHeader(
                    text = relativeDateText(day.date),
                    modifier = Modifier.animateItem().holdToSelect(day, state.selectionMode, actions),
                )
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

/** Held, selects every chapter of [day]; when they all are, deselects them. */
@Composable
private fun Modifier.holdToSelect(day: UpdateDay, selectionMode: Boolean, actions: UpdatesFeedActions): Modifier {
    val haptic = LocalHapticFeedback.current
    val label = stringResource(MR.strings.action_select_all)
    val select by rememberUpdatedState {
        val items = day.cards.flatMap { it.items }
        val all = items.any { !it.selected }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        // The first of a selection says where it starts, as a held row does
        items.forEachIndexed { index, item -> actions.select(item, all, !selectionMode && index == 0) }
    }
    return pointerInput(Unit) { detectTapGestures(onLongPress = { select() }) }
        .semantics {
            onLongClick(label) {
                select()
                true
            }
        }
}

/** Grouping, and Mihon's filters that go by a tap; the others stay in its filter sheet. */
@Composable
private fun FeedChips(enabled: Boolean) {
    val graph = remember { updatesGraph() }
    val grouping = graph.updateGrouping.bySeries
    val filters = graph.updatesPreferences
    val bySeries by grouping.collectAsState()
    val row = Modifier.fillMaxWidth().then(appLook.chipRow()).keepHorizontalSwipes()
    ScrollingChipRow(modifier = row, contentPadding = 16.dp) {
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
    CoverRow(
        cover = item.update.coverData,
        title = item.update.mangaTitle,
        read = item.update.read,
        selected = item.selected,
        onClick = {
            if (selectionMode) actions.select(item, !item.selected, false) else actions.openChapter(item)
        },
        onLongClick = withHaptic { actions.select(item, !item.selected, true) },
        onClickCover = { actions.openSeries(item) }.takeIf { !selectionMode },
        modifier = modifier,
        end = { DownloadButton(item, selectionMode, actions) },
    ) { ChapterLine(item) }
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
    CoverRow(
        cover = card.newest.update.coverData,
        title = card.newest.update.mangaTitle,
        read = !card.unread,
        selected = all,
        open = open,
        onClick = {
            if (selectionMode) card.items.forEach { actions.select(it, !all, false) } else onToggle()
        },
        onLongClick = withHaptic {
            if (all) {
                card.items.forEach { actions.select(it, false, false) }
            } else {
                actions.selectAll(card.items)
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
        end = {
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
        },
    ) {
        if (card.unread) UnreadDot()
        Text(
            text = if (card.selected > 0) {
                stringResource(MR.strings.neiro_updates_progress, card.selected, count)
            } else {
                pluralStringResource(MR.plurals.manga_num_chapters, count, grouped(count))
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** A chapter of an open card. */
@Composable
private fun ChapterRow(
    item: UpdatesItem,
    last: Boolean,
    selectionMode: Boolean,
    actions: UpdatesFeedActions,
    modifier: Modifier = Modifier,
) = UnderCoverRow(
    onClick = { if (selectionMode) actions.select(item, !item.selected, false) else actions.openChapter(item) },
    onLongClick = withHaptic { actions.select(item, !item.selected, true) },
    read = item.update.read,
    selected = item.selected,
    last = last,
    modifier = modifier,
    end = { DownloadButton(item, selectionMode, actions) },
) { ChapterLine(item) }

@Composable
private fun withHaptic(onLongClick: () -> Unit): () -> Unit {
    val haptic = LocalHapticFeedback.current
    return {
        onLongClick()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
    val said = stringResource(MR.strings.unread)
    Spacer(Modifier.semantics { contentDescription = said }.unreadDot(MaterialTheme.colorScheme.primary).height(8.dp))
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
