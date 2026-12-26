package neiro.story

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.downloads.rememberHiddenDownloads
import neiro.look.appLook
import neiro.look.asPart
import neiro.look.lookColors
import neiro.match.UnmatchedChips
import neiro.place.SeriesStand
import neiro.preview.appLocale
import neiro.preview.nextDay
import neiro.related.SeriesRelatedRow
import neiro.updates.SeriesUpdateNotice
import neiro.uploads.ChapterUploads
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/**
 * What stands above the chapters: the series, and what is to come. [bar] is the height of what stands over the top; null
 * where the series stands beside the chapters ([StoryPane]).
 */
fun storyItems(list: LazyListScope, story: Story, bar: Dp?) = with(list) {
    var count = 0
    fun part(key: String, content: @Composable () -> Unit) {
        item(key = key, contentType = key) { content() }
        count++
    }
    if (bar != null) part("story-about") { StoryHeader(story, bar, isPane = false) }
    part("story-facts") {
        Column {
            StoryFacts(story)
            if (bar != null) SeriesUpdateNotice(story.manga, story.state.isRefreshingData, story.actions.onRefresh)
        }
    }
    if (story.sheet.first.languagesOffered) part("story-languages") { LanguageLine(story) }
    if (story.sheet.first.groupsOffered) part("story-groups") { GroupLine(story) }
    if (story.filtered > 0) part("story-filtered") { FilteredLine(story) }
    if (bar != null && story.showsRelated(beside = false)) {
        part("story-like-this") { LikeThis(story) }
    }
    part("story-unmatched") {
        Column { UnmatchedChips(story.state, enabled = !story.state.isAnySelected) }
    }
    if (story.list.folded.isNotEmpty()) part("story-fold") { FoldLine(story) }
    // With volumes there either way: folding goes by where the first chapter is
    if (story.list.lead.isNotEmpty() || story.list.hasVolumes) {
        part("story-lead") {
            Column { story.list.lead.forEach { StoryLineRow(story, it) } }
        }
    }
    story.view.chaptersAt = count
}

/** What follows the last chapter. */
fun storyEnd(list: LazyListScope, story: Story) = with(list) {
    if (story.isRead) return@with
    item(key = "story-like-this", contentType = "story-like-this") { LikeThis(story) }
}

/** The page's left side where the screen has room for two. */
@Composable
fun StoryPane(story: Story, bar: Dp) {
    Column {
        StoryHeader(story, bar, isPane = true)
        SeriesUpdateNotice(story.manga, story.state.isRefreshingData, story.actions.onRefresh)
        LikeThis(story)
    }
}

/** How much is to come, and the filters. */
@Composable
private fun StoryFacts(story: Story) {
    val state = story.state
    if (state.chapters.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - 12.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text = whatComes(story).asPart()
        Text(
            text = text,
            style = appLook.fitted(MaterialTheme.typography.titleMedium, text),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        GoToButton(story)
        OrderWord(story)
        Word(
            text = stringResource(MR.strings.action_filter),
            color = if (state.filterActive) MaterialTheme.colorScheme.primary else lookColors.ink,
            enabled = !state.isAnySelected,
            onClick = story.actions.onFilter,
        )
    }
    val hidden = rememberHiddenDownloads(state)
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

/** "Unread · 62 filtered · Clear": the series' own filters, and the chapters they hide. */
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

/** "Next 58", "Up to date · Next around Friday" or how many chapters there are. */
@Composable
private fun whatComes(story: Story): String {
    val all = story.state.processedChapters.size
    val total = pluralStringResource(MR.plurals.manga_num_chapters, all, all)
    return when (story.stands) {
        SeriesStand.Kind.MIDDLE -> {
            // A few frames until it is known
            val stand = story.model.stand ?: return ""
            if (stand.isMissing) return stringResource(MR.strings.neiro_not_downloaded)
            stringResource(MR.strings.neiro_story_next, stand.left(story.state.processedChapters.map { it.chapter }))
        }
        SeriesStand.Kind.UP_TO_DATE -> {
            val locale = appLocale()
            val next = story.nextUpdate?.let { nextDay(it.toEpochMilliseconds(), locale) } ?: return total
            stringResource(MR.strings.neiro_story_next_around, next)
        }
        else -> total
    }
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
