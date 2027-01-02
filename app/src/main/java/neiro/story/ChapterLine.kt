package neiro.story

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Lock
import mihon.icons.materialsymbols.rounded.Schedule
import mihon.icons.materialsymbols.roundedfilled.Bookmark
import mihon.icons.materialsymbols.roundedfilled.MusicNote
import neiro.chapters.chapterNumber
import neiro.look.ChapterNumber
import neiro.look.CoverColors
import neiro.look.LookIcon
import neiro.look.Quiet
import neiro.look.Rail
import neiro.look.RailMark
import neiro.look.appLocale
import neiro.look.appLook
import neiro.look.asPart
import neiro.look.besideRail
import neiro.look.dotted
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.look.lookIcon
import neiro.look.lookListHeading
import neiro.look.movingCoverColors
import neiro.look.pickedRow
import neiro.preview.ChapterCounts
import neiro.preview.ChapterRow
import neiro.preview.GroupCredit
import neiro.preview.progress
import neiro.preview.rememberChapterRow
import neiro.preview.rowFacts
import neiro.uploads.ChapterUploads
import neiro.uploads.RAIL
import neiro.uploads.UploadPicks
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale

/** What the row of [item] shows besides what Mihon passes it. */
@Composable
fun rememberRow(story: Story, item: ChapterList.Item): ChapterRow {
    val list = story.list
    val sheet = story.sheet.first
    val keptRow = story.kept[item.chapter.url]
    val row = rememberChapterRow(story.manga, item, story.languages, sheet.languageDisplay, keptRow)
    val isHere = list.here == item.id
    val picks = story.state.listFilter.picks
    val isPicked = remember(row.uploads, picks) {
        val all = row.uploads?.all.orEmpty()
        picks.isNotEmpty() && all.isNotEmpty() && UploadPicks.Lookup(picks, listOf(all)).pick(all)?.id == item.id
    }
    val uploads = row.uploads
    val onUploads = remember(uploads, story.view) { { if (uploads != null) story.view.toggle(uploads) } }
    return row.copy(
        isOpen = uploads != null && story.view.isOpen(uploads),
        onUploads = onUploads,
        isPicked = isPicked,
        credit = creditOf(item.chapter, sheet.usualGroup, sheet.groupsOffered, sheet.facts?.isOnly(item.id) == true),
        cover = if (isHere || item.chapter.read) story.manga.asMangaCover() else null,
        isHere = isHere,
        isRailAtEnd = story.isAtEnd,
        share = if (isHere) story.model.share else 0f,
        readAbove = list.readAbove(item.id),
        // Beside the series the line goes on after the last one
        readBelow = list.readBelow(item.id) ?: false.takeIf { story.view.pane != null },
        volume = row.volume.takeUnless { list.hasVolumes },
    )
}

/** How a row names the groups of [chapter], [usual] being the one most are by, null where every row names its own. */
internal fun creditOf(chapter: Chapter, usual: String?, isOffered: Boolean, isOnly: Boolean): GroupCredit = when {
    !isOffered -> GroupCredit.NONE
    usual == null -> GroupCredit.NAMED
    usual in ChapterUploads.filterGroupsOf(chapter) -> GroupCredit.NONE
    isOnly -> GroupCredit.ONLY
    else -> GroupCredit.NAMED
}

/** How far a chapter is read: the [page] as in every row, and only without one the [share], known where reading goes on. */
internal fun readTo(page: String?, share: Float, locale: Locale): String? = page ?: progress(share, locale)

/**
 * A chapter: its number, its name over what is worth saying about it, its download. In place of Mihon's row, inside
 * its swipe actions.
 */
@Composable
fun ChapterLine(
    title: String,
    date: String?,
    readProgress: String?,
    scanlator: String?,
    thumbnail: Any?,
    thumbnailRatio: Float,
    row: ChapterRow?,
    read: Boolean,
    bookmark: Boolean,
    selected: Boolean,
    downloadIndicatorEnabled: Boolean,
    downloadState: () -> Download.State,
    downloadProgress: () -> Int,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
    onDownloadClick: ((ChapterDownloadAction) -> Unit)?,
): Boolean {
    if (row == null) return false
    val look = appLook
    val colors = lookColors
    val isQuiet = read || row.locked
    // Told from the unread at a glance, also where the look's quiet text is nearly as light
    val quiet = if (read) colors.done else colors.mid
    val ink = if (isQuiet) quiet else colors.ink
    val name = remember(title, row.number) { titleWithout(title, row.number) }
    val shownDate = date.takeIf { row.isDated && it != stringResource(MR.strings.not_applicable) }
    // Without a name of its own its number is the title, and the rest one line beside it
    val isNamed = name.isNotEmpty()
    val cover = row.cover?.let { movingCoverColors(it) }
    val unread = stringResource(MR.strings.unread)
    Row(
        modifier = Modifier
            .pickedRow(selected)
            .storyRail(row, read, cover)
            .semantics {
                this.selected = selected
                if (!read) stateDescription = unread
            }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .fillMaxWidth()
            .heightIn(min = if (isNamed || thumbnail != null) 56.dp else 48.dp)
            // The download mark has 8 round it
            .besideRail(row.isRailAtEnd, end = look.margin - 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val number = ChapterNumber(
            text = row.number?.localDigits(),
            isQuiet = isQuiet,
            isHere = row.isHere,
            share = row.share,
            container = cover?.container ?: colors.ink,
            content = cover?.content ?: colors.bg,
            isRailAtEnd = row.isRailAtEnd,
        )
        look.chapterNumber(number)
        if (thumbnail != null) Thumbnail(thumbnail, thumbnailRatio, isQuiet)
        Column(Modifier.weight(1f).padding(start = 8.dp, top = 6.dp, bottom = 6.dp)) {
            val hasMarks = bookmark || row.hasMusic || row.locked
            if (isNamed) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = name,
                        modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = title },
                        color = ink,
                        style = look.fitted(MaterialTheme.typography.bodyLarge, name),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (hasMarks) Marks(row, bookmark, Modifier.padding(start = 6.dp))
                }
            }
            val readTo = readTo(readProgress, row.share, appLocale())
            val who = scanlator?.let {
                when (row.credit) {
                    GroupCredit.NONE -> null
                    GroupCredit.NAMED -> it
                    GroupCredit.ONLY -> stringResource(MR.strings.neiro_uploads_only, it)
                }
            }
            val picked = stringResource(MR.strings.neiro_uploads_picked).takeIf { row.isPicked }
            val group = who ?: scanlator.takeIf { row.isPicked }
            val rest =
                listOfNotNull(picked, readTo) +
                    rowFacts(row, title, shownDate.takeIf { isNamed || row.unlocksAt == null })
            val facts = listOfNotNull(group) + rest
            if (!isNamed || facts.isNotEmpty() || row.views != null || row.likes != null) {
                // The counts under the facts where both don't fit
                FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
                    if (!isNamed || facts.isNotEmpty()) {
                        val said = (listOf(title) + facts).joinToString()
                        Facts(
                            group = group,
                            rest = rest,
                            color = quiet,
                            modifier = Modifier.padding(end = if (facts.isEmpty()) 0.dp else 8.dp).then(
                                if (isNamed) Modifier else Modifier.clearAndSetSemantics { contentDescription = said },
                            ),
                        )
                    }
                    if (hasMarks && !isNamed) Marks(row, bookmark, Modifier.padding(end = 8.dp))
                    Row { ChapterCounts(row, quiet) }
                }
            }
            row.note?.let {
                Text(
                    text = it,
                    color = quiet,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        row.uploads?.let { UploadsMark(it.copies.others.size, row.isOpen, row.onUploads) }
        if (!row.locked) {
            ChapterDownloadIndicator(
                enabled = downloadIndicatorEnabled,
                downloadStateProvider = downloadState,
                downloadProgressProvider = downloadProgress,
                onClick = { onDownloadClick?.invoke(it) },
                chapterId = row.id,
            )
        }
    }
    return true
}

/**
 * The [group] a chapter is by and the [rest] on one line. A long name gives way, not the date; where little of it would
 * be left it is on a line of its own.
 */
@Composable
private fun Facts(group: String?, rest: List<String>, color: Color, modifier: Modifier) {
    val style = MaterialTheme.typography.bodySmall
    if (group == null || rest.isEmpty()) {
        return Quiet(group?.asPart() ?: rest.dotted(), modifier, color, style, maxLines = 2)
    }
    Layout(
        content = {
            Quiet(group.asPart(), color = color, style = style)
            Quiet(" · ", color = color, style = style)
            Quiet(rest.dotted(), color = color, style = style, maxLines = 2)
        },
        modifier = modifier,
    ) { (name, dot, facts), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val between = dot.measure(loose)
        val after = facts.measure(loose)
        val room = constraints.maxWidth - between.width - after.width
        val isStacked = room < minOf(name.maxIntrinsicWidth(loose.maxHeight), LEAST_NAME.roundToPx())
        val first = name.measure(if (isStacked) loose else loose.copy(maxWidth = room))
        if (isStacked) {
            layout(maxOf(first.width, after.width), first.height + after.height) {
                first.placeRelative(0, 0)
                after.placeRelative(0, first.height)
            }
        } else {
            layout(first.width + between.width + after.width, maxOf(first.height, after.height)) {
                first.placeRelative(0, 0)
                between.placeRelative(first.width, 0)
                after.placeRelative(first.width + between.width, 0)
            }
        }
    }
}

private val LEAST_NAME = 56.dp

@Composable
private fun Modifier.storyRail(row: ChapterRow, read: Boolean, cover: CoverColors?): Modifier {
    val look = appLook
    val rail = Rail(
        above = row.readAbove != null,
        below = row.readBelow != null || row.isOpen,
        done = read,
        doneAbove = row.readAbove == true,
        doneBelow = row.readBelow ?: read,
        mark = if (row.isHere) RailMark.HERE else RailMark.NONE,
        color = cover?.container ?: lookColors.mid,
        isAtEnd = row.isRailAtEnd,
    )
    return then(look.rail(rail, look.margin + RAIL))
}

@Composable
private fun Thumbnail(model: Any, ratio: Float, isQuiet: Boolean) {
    // A dead one leaves no hole
    var isGone by remember(model) { mutableStateOf(false) }
    if (isGone) return
    AsyncImage(
        model = model,
        placeholder = ColorPainter(lookColors.rule),
        onError = { isGone = true },
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .padding(start = 4.dp, top = 4.dp, bottom = 4.dp)
            .height(48.dp)
            .aspectRatio(ratio.coerceIn(0.5f, 1.8f))
            .clip(appLook.thumbnailShape)
            .alpha(if (isQuiet) 0.5f else 1f),
    )
}

/** What is set on a chapter, or keeps it from being read. */
@Composable
private fun Marks(row: ChapterRow, bookmark: Boolean, modifier: Modifier) = Row(
    modifier,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    if (bookmark) {
        val icon = lookIcon(LookIcon.BOOKMARK, MaterialSymbols.RoundedFilled.Bookmark, selected = true)
        Mark(icon, MR.strings.action_filter_bookmarked)
    }
    if (row.hasMusic) Mark(MaterialSymbols.RoundedFilled.MusicNote, MR.strings.preview_music)
    if (row.locked) {
        val icon = if (row.unlocksAt != null) MaterialSymbols.Rounded.Schedule else MaterialSymbols.Rounded.Lock
        Mark(icon, MR.strings.preview_locked)
    }
}

@Composable
private fun Mark(icon: ImageVector, said: StringResource) = Icon(
    imageVector = icon,
    contentDescription = stringResource(said),
    modifier = Modifier.size(16.dp),
    tint = lookColors.mid,
)

/** What isn't listed at a gap between two chapters. */
@Composable
fun MissingLine(story: Story, missing: ChapterList.MissingCount): Boolean {
    story.list.at(missing).forEach { StoryLineRow(story, it) }
    return true
}

/**
 * Where a volume begins, its number. Chapters nobody has, by the first of their numbers and how many: a tap looks for the series elsewhere. Or chapters
 * only hidden groups have: a tap shows the first of those in Groups.
 */
@Composable
internal fun StoryLineRow(story: Story, line: StoryLine) {
    val rail = Rail(above = true, below = true, mark = RailMark.GAP, isAtEnd = story.isAtEnd)
    when (line) {
        is StoryLine.Volume -> VolumeLine(story, line)

        is StoryLine.Missing -> ListLine(
            rail = rail,
            number = line.first?.toString()?.localDigits(),
            text = pluralStringResource(MR.plurals.neiro_chapters_missing, line.count, line.count),
            onClickLabel = stringResource(MR.strings.action_global_search),
            onClick = { story.actions.onSearch(story.manga.title, true) },
        )

        is StoryLine.Hidden -> {
            val numbers = line.chapters.map { formatChapterNumber(it.chapterNumber) }
            val isBlocked = line.groups.all { ChapterUploads.normalized(it) in story.sheet.first.blocked }
            val groups = line.groups.joinToString().ifEmpty { stringResource(MR.strings.unknown) }
            val why = if (isBlocked) MR.strings.neiro_uploads_only_blocked else MR.strings.neiro_uploads_only_hidden
            ListLine(
                rail = rail,
                number = numbers.first(),
                text = listOfNotNull(
                    "${numbers.first()}–${numbers.last()}".takeIf { numbers.size > 1 },
                    stringResource(why, groups),
                ).dotted(),
                onClickLabel = stringResource(MR.strings.neiro_chapters_groups),
                end = stringResource(MR.strings.neiro_story_unfold),
                onClick = { story.view.openGroups(at = line.groups.firstOrNull() ?: ChapterUploads.UNKNOWN) },
            )
        }
    }
}

@Composable
private fun VolumeLine(story: Story, line: StoryLine.Volume) {
    val look = appLook
    val rail = line.readAbove?.let {
        val color = movingCoverColors(story.manga.asMangaCover()).container
        Rail(
            above = true,
            below = true,
            done = line.read,
            doneAbove = it,
            doneBelow = line.read,
            color = color,
            isAtEnd = story.isAtEnd,
        )
    }
    Box(
        modifier = Modifier
            .then(if (rail != null) look.rail(rail, look.margin + RAIL) else Modifier)
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .besideRail(story.isAtEnd),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = line.number?.let {
                // "Season 2" is a name already
                if (it.first().isDigit()) stringResource(MR.strings.neiro_story_volume, it.localDigits()) else it
            }
                ?: stringResource(MR.strings.neiro_story_no_volume),
            modifier = Modifier.semantics { heading() },
            style = lookListHeading() ?: MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** "62 read": the chapters before your place, which a tap lists. */
@Composable
internal fun FoldLine(story: Story) {
    val folded = story.list.folded
    val read = remember(folded) { folded.count { it.read } }
    val unread = folded.size - read
    val said = listOfNotNull(
        stringResource(MR.strings.neiro_story_count_read, read).takeIf { read > 0 },
        pluralStringResource(MR.plurals.neiro_story_unread, unread, unread).takeIf { unread > 0 },
    )
    val isOpen = story.view.foldOpen
    val cover = movingCoverColors(story.manga.asMangaCover())
    val next = (story.list.items.firstOrNull() as? ChapterList.Item)?.chapter?.read ?: true
    val action = stringResource(if (isOpen) MR.strings.neiro_story_fold else MR.strings.neiro_story_unfold)
    ListLine(
        rail = Rail(
            above = false,
            below = true,
            done = true,
            doneBelow = next,
            color = cover.container,
            isAtEnd = story.isAtEnd,
        ),
        number = null,
        text = said.dotted(),
        onClickLabel = action,
        end = action,
        onClick = story::toggleFold,
    )
}

/** A line between the chapters that isn't one. */
@Composable
private fun ListLine(
    rail: Rail,
    number: String?,
    text: String,
    onClickLabel: String,
    end: String? = null,
    onClick: () -> Unit,
) {
    val look = appLook
    Row(
        modifier = Modifier
            .then(look.rail(rail, look.margin + RAIL))
            .combinedClickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .besideRail(rail.isAtEnd),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) {
            look.chapterNumber(ChapterNumber(number, isQuiet = true))
            Spacer(Modifier.width(8.dp))
        }
        Box(Modifier.weight(1f, fill = false).then(look.line()), contentAlignment = Alignment.CenterStart) {
            Quiet(text, style = MaterialTheme.typography.labelLarge)
        }
        if (end != null) {
            Text(
                text = end,
                modifier = Modifier.padding(start = 12.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }
    }
}
