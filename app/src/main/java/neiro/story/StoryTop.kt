package neiro.story

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import neiro.downloads.rememberHiddenDownloads
import neiro.home.movingCoverColors
import neiro.look.Rail
import neiro.look.appLook
import neiro.look.asPart
import neiro.look.lookColors
import neiro.match.UnmatchedChips
import neiro.related.SeriesRelatedRow
import neiro.updates.SeriesUpdateNotice
import neiro.uploads.ChapterUploads
import neiro.uploads.RAIL
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** What stands above the chapters: the series, unless it is beside them ([isPane], [StoryPane]), and how many there are. */
fun storyItems(list: LazyListScope, story: Story, isPane: Boolean) = with(list) {
    var count = 0
    fun part(key: String, content: @Composable () -> Unit) {
        val isFirst = count == 0
        item(key = key, contentType = key) {
            // Under what unfolds in the header
            if (isPane || isFirst) content() else Column(story.view.unfolds.lead) { content() }
        }
        count++
    }
    if (isPane) {
        part("story-banner") { BannerRoom(story) }
    } else {
        part("story-about") { StoryHeader(story, isPane = false) }
    }
    if (story.state.chapters.isNotEmpty()) part("story-facts") { StoryFacts(story) }
    if (story.filtered > 0) part("story-filtered") { FilteredLine(story) }
    part("story-notes") {
        Column {
            HiddenDownloads(story)
            if (!isPane) SeriesUpdateNotice(story.manga, story.state.isRefreshingData, story.actions.onRefresh)
        }
    }
    if (story.sheet.first.languagesOffered) part("story-languages") { LanguageLine(story) }
    if (story.sheet.first.groupsOffered) part("story-groups") { GroupLine(story) }
    if (!isPane && story.showsRelated(beside = false)) {
        part("story-like-this") { LikeThis(story) }
    }
    if (story.work.unmatched.isNotEmpty()) {
        part("story-unmatched") {
            Column { UnmatchedChips(story.work, enabled = !story.state.isAnySelected) }
        }
    }
    val aboveLine = count
    if (story.list.folded.isNotEmpty()) part("story-fold") { FoldLine(story) }
    // With volumes there either way: folding goes by where the first chapter is
    if (story.list.lead.isNotEmpty() || story.list.hasVolumes) {
        part("story-lead") {
            Column { story.list.lead.forEach { StoryLineRow(story, it) } }
        }
    }
    story.view.chaptersAt = count
    story.view.rows = story.rows.size
    story.view.lineAt = if (story.list.folded.isNotEmpty() || story.list.isLed) aboveLine else count
}

/** Where the chapters stand beside the series: their line goes on after the last one, into the foot's. */
fun storyTail(list: LazyListScope, story: Story) = with(list) {
    if (story.list.items.isEmpty()) return@with
    item(key = LINE_END, contentType = LINE_END) {
        val cover = movingCoverColors(story.manga.asMangaCover())
        val rail = Rail(
            above = true,
            below = true,
            doneAbove = story.list.endsRead,
            color = cover.container,
            isAtEnd = story.isAtEnd,
        )
        Spacer(
            story.view.unfolds.tail.then(appLook.rail(rail, appLook.margin + RAIL)).fillMaxWidth()
                .height(appLook.railRoom),
        )
    }
    story.view.unfolds.end(this)
}

internal const val LINE_END = "story-line-end"

/** What follows the last chapter. */
fun storyEnd(list: LazyListScope, story: Story) = with(list) {
    if (!story.isRead) {
        item(key = "story-like-this", contentType = "story-like-this") {
            Box(story.view.unfolds.tail) { LikeThis(story) }
        }
    }
    story.view.unfolds.end(this)
}

/** The series' own side where the screen has room for two. */
@Composable
fun StoryPane(story: Story) {
    Column(story.paneArrives()) {
        StoryHeader(story, isPane = true)
        Column(story.view.paneUnfolds.lead) {
            SeriesUpdateNotice(story.manga, story.state.isRefreshingData, story.actions.onRefresh)
            LikeThis(story)
        }
    }
}

/** "12 downloaded hidden": those the filters or hidden groups keep off the list. */
@Composable
private fun HiddenDownloads(story: Story) {
    if (story.state.chapters.isEmpty()) return
    val hidden = rememberHiddenDownloads(story.manga, story.work)
    if (hidden > 0) {
        Quiet(
            text = pluralStringResource(MR.plurals.neiro_downloads_hidden, hidden, hidden),
            modifier = Modifier.padding(horizontal = appLook.margin).padding(bottom = 8.dp),
        )
    }
}

/** "Harbour 112 of 120 · 3 more groups ›": who most of the chapters are by. Opens Groups. */
@Composable
private fun GroupLine(story: Story) {
    val sheet = story.sheet.first
    val total = sheet.groups.total
    val usual = sheet.usualGroup
    val name =
        usual?.ifEmpty { stringResource(MR.strings.unknown) } ?: stringResource(MR.strings.neiro_uploads_mode_all)
    val coverage = usual?.let { sheet.facts?.coverage?.get(ChapterUploads.normalized(it)) }
    val rest = if (usual == null) {
        " · " + pluralStringResource(MR.plurals.neiro_uploads_groups, total, total).asPart()
    } else {
        coverage?.let { " " + stringResource(MR.strings.neiro_uploads_coverage, it.chapters, it.total) }.orEmpty() +
            " · " + pluralStringResource(MR.plurals.neiro_uploads_more_groups, total - 1, total - 1).asPart()
    }
    OpeningLine(story, onClick = { story.view.openGroups() }) {
        LineName(name)
        Quiet("$rest ›", Modifier.weight(1f, fill = false))
    }
}

/** A line about the chapters; a tap anywhere on it opens what changes that. */
@Composable
internal fun OpeningLine(
    story: Story,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) = Row(
    modifier
        .fillMaxWidth()
        .clickable(enabled = !story.state.isAnySelected, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp)
        .padding(horizontal = appLook.margin),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** What a line about the chapters is about, before its quieter rest. */
@Composable
internal fun LineName(text: String, modifier: Modifier = Modifier) = Text(
    text = text,
    modifier = modifier,
    style = appLook.fitted(MaterialTheme.typography.titleSmall, text),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** "Unread · 62 hidden · Clear": the series' own filters, and the chapters they hide. */
@Composable
private fun FilteredLine(story: Story) = Row(
    Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val count = story.filtered
    Row(
        Modifier.weight(1f).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val names = story.sheet.first.filterNames.map { stringResource(it) }
        LineName(names.joinToString(", "), Modifier.weight(1f, fill = false))
        Quiet(" · " + pluralStringResource(MR.plurals.neiro_story_filtered, count, count).asPart())
    }
    Word(stringResource(MR.strings.neiro_story_clear), story.sheet.second.onClearFilters)
}

/** A word that does something, without a button's frame. */
@Composable
internal fun Word(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = lookColors.ink,
    enabled: Boolean = true,
) = Box(
    modifier
        .clip(MaterialTheme.shapes.extraLarge)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp)
        .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.MiddleEllipsis,
    )
}

@Composable
private fun LikeThis(story: Story) {
    if (story.related.isEmpty()) return
    SeriesRelatedRow(story.manga.id, story.related, Modifier.padding(vertical = 8.dp))
}

@Composable
internal fun Quiet(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = lookColors.mid,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = 1,
    autoSize: TextAutoSize? = null,
) = Text(
    text = text,
    modifier = modifier,
    color = color,
    style = appLook.fitted(style, text),
    autoSize = autoSize,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)
