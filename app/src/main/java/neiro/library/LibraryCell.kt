package neiro.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.library.components.DownloadsBadge
import eu.kanade.presentation.library.components.LanguageBadge
import eu.kanade.presentation.library.components.UnreadBadge
import eu.kanade.tachiyomi.ui.library.LibraryItem
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import neiro.gestures.CoverAction
import neiro.look.Hold
import neiro.look.LookIcon
import neiro.look.appLook
import neiro.look.coverFlies
import neiro.look.grouped
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookIcon
import neiro.look.lookSelected
import neiro.look.unreadDot
import neiro.look.wholeWords
import neiro.story.Quiet
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.BadgeGroup
import tachiyomi.presentation.core.i18n.stringResource

/** What a series in the library does. Its cover opens it in place, its name goes to its page. */
internal class CellActions(
    val onOpen: () -> Unit,
    val onPage: () -> Unit,
    val onSelect: () -> Unit,
    /** Of the cover; null for nothing. */
    val hold: Hold?,
    /** Whether [onOpen] goes there too. */
    val opensPage: Boolean,
    val onRead: () -> Unit,
    /** Null without the button on the covers. */
    val onContinue: (() -> Unit)?,
    /** Whether others have it. */
    val hasContinue: Boolean,
)

/** Whether a series has its name beside its cover, with gestures of its own. */
internal val LibraryDisplayMode.hasName: Boolean
    get() = this == LibraryDisplayMode.List || this == LibraryDisplayMode.ComfortableGrid

/** A series in the library, in a grid or a list; while [selecting], a tap anywhere picks it. */
@Composable
internal fun LibraryCell(
    item: LibraryItem,
    displayMode: LibraryDisplayMode,
    isSelected: Boolean,
    selecting: Boolean,
    actions: CellActions,
) {
    val library = item.libraryManga
    val title = library.manga.title
    val total = library.totalChapters.toInt()
    val read = library.readCount.toInt()
    val share = if (total == 0) 0f else read.toFloat() / total
    val said = stringResource(MR.strings.neiro_read_of, read, total)
    val page = stringResource(MR.strings.neiro_live_series_page)
    val resume = stringResource(MR.strings.action_resume)
    val select = stringResource(CoverAction.SELECT.title)
    // The whole series to a screen reader: its name beside it says no more
    val cover = Modifier
        .combinedClickable(
            onClickLabel = when {
                selecting -> null
                actions.opensPage -> page
                else -> stringResource(MR.strings.neiro_tray_open)
            },
            onLongClickLabel = actions.hold?.label,
            onLongClick = actions.hold?.run,
            onClick = actions.onOpen,
        )
        .semantics {
            contentDescription = title
            if (total > 0) stateDescription = said
            if (selecting) selected = isSelected
            if (!selecting) {
                customActions = listOf(
                    CustomAccessibilityAction(page) { true.also { actions.onPage() } },
                    CustomAccessibilityAction(resume) { true.also { actions.onRead() } },
                    CustomAccessibilityAction(select) { true.also { actions.onSelect() } },
                )
            }
        }
    val name = Modifier
        .combinedClickable(onLongClick = actions.onSelect, onClick = actions.onPage)
        .clearAndSetSemantics {}
    when (displayMode) {
        LibraryDisplayMode.List -> ListCell(item, share, isSelected, cover, name, actions)
        LibraryDisplayMode.ComfortableGrid -> Column {
            CellCover(item, share, isSelected, actions.onContinue, cover)
            Column(name.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp)) {
                CellName(title)
                Facts(item)
            }
        }
        else -> {
            val isNamed = displayMode == LibraryDisplayMode.CompactGrid
            CellCover(item, share, isSelected, actions.onContinue, cover, if (isNamed) "" else title) {
                if (isNamed) NameOnCover(title, actions.onContinue != null, foot = coverFoot(share))
                BadgeGroup(Modifier.align(Alignment.TopStart).padding(4.dp)) {
                    val badges = item.badges
                    DownloadsBadge(badges.downloadCount)
                    UnreadBadge(badges.unreadCount)
                    LanguageBadge(badges.isLocal, badges.sourceLanguage)
                }
            }
        }
    }
}

@Composable
private fun ListCell(
    item: LibraryItem,
    share: Float,
    isSelected: Boolean,
    cover: Modifier,
    name: Modifier,
    actions: CellActions,
) {
    val margin = appLook.margin
    Row(
        modifier = Modifier.fillMaxWidth().then(if (isSelected) lookSelected() ?: Modifier else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Out to the screen's side, so it is large enough for a finger
        Box(cover.padding(start = margin, top = 8.dp, bottom = 8.dp)) {
            CellCover(item, share, isSelected, onContinue = null, touch = Modifier.width(LIST_COVER))
        }
        Column(name.weight(1f).padding(start = 12.dp, top = 8.dp, end = margin, bottom = 8.dp)) {
            CellName(item.libraryManga.manga.title)
            Facts(item)
        }
        val end = Modifier.padding(end = margin - 8.dp)
        if (actions.onContinue != null) {
            ContinueMark(actions.onContinue, end)
        } else if (actions.hasContinue) {
            // The others' lines are as long
            Spacer(end.width(MARK_TOUCH))
        }
    }
}

/** [title] is on a cover that is missing: empty where [marks] say it. */
@Composable
private fun CellCover(
    item: LibraryItem,
    share: Float,
    isSelected: Boolean,
    onContinue: (() -> Unit)?,
    touch: Modifier,
    title: String = item.libraryManga.manga.title,
    marks: @Composable BoxScope.() -> Unit = {},
) {
    val data = item.libraryManga.manga.asMangaCover()
    val look = appLook
    GridCover(data, title, isSelected, touch, Modifier.coverFlies(data, share).then(look.coverProgress(share))) {
        marks()
        val mark = Modifier.align(Alignment.BottomEnd).padding(bottom = coverFoot(share))
        if (onContinue != null) ContinueMark(onContinue, mark)
    }
}

/** A cover as wide as its place, [marks] on it and the check over all while it [isSelected]. */
@Composable
internal fun GridCover(
    cover: MangaCover,
    title: String,
    isSelected: Boolean,
    touch: Modifier = Modifier,
    picture: Modifier = Modifier,
    marks: @Composable BoxScope.() -> Unit = {},
) {
    val shape = lookCoverShape(MaterialTheme.shapes.extraSmall)
    val colors = lookColors
    Box(Modifier.clip(shape).then(touch)) {
        val picked = if (isSelected) Modifier.graphicsLayer { alpha = 0.55f } else Modifier
        appLook.cover(cover, title, Modifier.fillMaxWidth().then(picked).then(picture))
        marks()
        if (isSelected) {
            Box(Modifier.matchParentSize().border(3.dp, colors.accent, shape))
            Icon(
                lookIcon(LookIcon.CHECK, MaterialSymbols.Rounded.Check, selected = true),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(colors.accent, lookCoverShape(CircleShape))
                    .padding(4.dp)
                    .size(20.dp),
                tint = colors.onAccent,
            )
        }
    }
}

/** What the look takes of the cover's foot to say how much is read. */
@Composable
private fun coverFoot(share: Float): Dp = if (share > 0f) appLook.coverProgressHeight else 0.dp

@Composable
private fun CellName(title: String) = Text(
    text = title,
    style = appLook.fitted(MaterialTheme.typography.titleSmall, title),
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun BoxScope.NameOnCover(title: String, isBesideMark: Boolean, foot: Dp) = Text(
    text = title,
    modifier = Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .padding(bottom = foot)
        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
        .padding(start = 6.dp, end = 6.dp, top = 24.dp, bottom = 5.dp)
        .then(if (isBesideMark) Modifier.clearOfMark() else Modifier),
    color = Color.White,
    style = appLook.fitted(MaterialTheme.typography.labelMedium, title),
    autoSize = if (isBesideMark) wholeWords(appLook.fitted(MaterialTheme.typography.labelMedium, title)) else null,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

/** Before [ContinueMark], or over it where only a few letters fit there. */
private fun Modifier.clearOfMark() = layout { measurable, constraints ->
    val mark = 34.dp.roundToPx()
    val beside = constraints.maxWidth - mark
    val isOver = beside < 12.sp.toPx() * 5
    val wide = if (isOver) constraints.maxWidth else beside
    val name = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, name.height + if (isOver) mark else 0) { name.placeRelative(0, 0) }
}

/** What there is to read and what is on the device; in the accent when some came in since it was last read. */
@Composable
private fun Facts(item: LibraryItem) {
    val badges = item.badges
    // On a second line where the text is large
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (badges.unreadCount > 0) {
            val color = if (item.hasNew) lookColors.accent else lookColors.mid
            Quiet(
                text = grouped(badges.unreadCount.toInt()),
                modifier = Modifier.unreadDot(color),
                color = color,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (badges.downloadCount > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    lookIcon(LookIcon.DOWNLOAD, MaterialSymbols.Rounded.Check, selected = true),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = lookColors.mid,
                )
                Quiet(grouped(badges.downloadCount), style = MaterialTheme.typography.bodySmall)
            }
        }
        val from = if (badges.isLocal) stringResource(MR.strings.label_local) else badges.sourceLanguage.uppercase()
        if (from.isNotEmpty()) Quiet(from, style = MaterialTheme.typography.bodySmall)
    }
}

private val LibraryItem.hasNew: Boolean
    get() {
        val fetched = libraryManga.chapterFetchedAt ?: return false
        return libraryManga.lastRead?.let { fetched > it } ?: false
    }

/** Reads on from here; the touch area is larger than the mark. */
@Composable
private fun ContinueMark(onClick: () -> Unit, modifier: Modifier) = Box(
    modifier.size(MARK_TOUCH).clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) {
    Icon(
        MaterialSymbols.RoundedFilled.PlayArrow,
        contentDescription = stringResource(MR.strings.action_resume),
        modifier = Modifier.background(lookColors.bg, lookCoverShape(CircleShape)).padding(6.dp).size(18.dp),
        tint = lookColors.ink,
    )
}

private val MARK_TOUCH = 44.dp

/** How wide a cover is in the list. */
internal val LIST_COVER = 44.dp
