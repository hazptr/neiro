package neiro.story

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.util.system.openInBrowser
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ChromeReaderMode
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.CopyAll
import mihon.icons.materialsymbols.rounded.Link
import mihon.icons.materialsymbols.rounded.Person
import neiro.downloads.rememberHiddenDownloads
import neiro.gestures.Gesture
import neiro.home.HomeMenuBox
import neiro.home.HomeMenuItem
import neiro.home.movingCoverColors
import neiro.look.CoverFlights
import neiro.look.PictureEdge
import neiro.look.appLook
import neiro.look.lookColors
import neiro.match.UnmatchedChips
import neiro.place.SeriesStand
import neiro.preview.BannerPicture
import neiro.preview.appLocale
import neiro.preview.compactCount
import neiro.preview.contentRatingLabel
import neiro.preview.firstOf
import neiro.preview.nextDay
import neiro.preview.percent
import neiro.preview.progress
import neiro.preview.rememberBanner
import neiro.preview.shownAltTitles
import neiro.preview.shownExtraInfo
import neiro.preview.shownLinks
import neiro.preview.shownRating
import neiro.preview.shownTrackers
import neiro.preview.statItems
import neiro.preview.statusText
import neiro.preview.translatedFrom
import neiro.related.SeriesRelatedRow
import neiro.updates.SeriesUpdateNotice
import neiro.uploads.ChapterUploads
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.model.legacyLang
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
    if (bar != null) part("story-about") { Column { StoryIntro(story, bar, INTRO_LINES) } }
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
        StoryIntro(story, bar, PANE_LINES)
        SeriesUpdateNotice(story.manga, story.state.isRefreshingData, story.actions.onRefresh)
        LikeThis(story)
    }
}

/** Opens About; [onHold] is what [held] does. */
@Composable
private fun Modifier.aboutClick(story: Story, held: Gesture, onHold: () -> Unit): Modifier = combinedClickable(
    onClickLabel = stringResource(MR.strings.preview_about),
    onLongClickLabel = stringResource(held.does),
    onLongClick = onHold,
    onClick = { story.view.aboutOpen = true },
)

/** [content] on the modifier that opens About and, held, the menu of what there is to copy. */
@Composable
private fun CopyBox(story: Story, modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
    val items = remember(story.manga, story.actions) {
        copied(story.manga).map { (label, icon, text) -> HomeMenuItem(label, icon) { story.actions.onCopy(text) } } +
            listOfNotNull(
                story.actions.onCopyLink?.let {
                    HomeMenuItem(MR.strings.neiro_copy_link, MaterialSymbols.Rounded.Link, it)
                },
            )
    }
    HomeMenuBox(items, modifier, title = MR.strings.copy) { openMenu ->
        content(Modifier.fillMaxWidth().aboutClick(story, Gesture.PAGE_DESCRIPTION, openMenu))
    }
}

/** What there is to copy of [manga], by its name. */
internal fun copied(manga: Manga): List<Triple<StringResource, ImageVector, String>> = listOf(
    Triple(MR.strings.title, MaterialSymbols.Rounded.Book, manga.title),
    Triple(MR.strings.neiro_copy_names, MaterialSymbols.Rounded.CopyAll, manga.shownAltTitles.joinToString("\n")),
    Triple(MR.strings.author, MaterialSymbols.Rounded.Person, manga.author.orEmpty().trim()),
    Triple(
        MR.strings.neiro_copy_description,
        MaterialSymbols.AutoMirroredRounded.ChromeReaderMode,
        plainDescription(manga.description),
    ),
).filter { (_, _, text) -> text.isNotBlank() }

/** "Nila Harrow · Ongoing · Moon Press · From Korean · Teen ›" */
@Composable
private fun facts(story: Story): String = listOfNotNull(
    story.manga.author?.let(::firstOf),
    statusText(story.manga.status),
    story.state.sourceName,
    translatedFrom(story.manga, story.state.source.legacyLang),
    story.manga.contentRating?.let { stringResource(contentRatingLabel(it)) },
).joinToString(" · ") + " ›"

/** The series under its banner: its cover and names, how others like it, what it is about in [lines], and links. */
@Composable
private fun StoryIntro(story: Story, bar: Dp, lines: Int) {
    val view = story.view
    val manga = story.manga
    val banner = rememberBanner(manga)
    if (banner != null) {
        val color = movingCoverColors(manga.asMangaCover()).container
        val edge = appLook.pictureEdge(PictureEdge.FOOT, story.model.share, color)
        BannerPicture(banner, Modifier.fillMaxWidth().height(bar + BANNER_UNDER_BAR).then(edge))
    }
    val coverLabel = stringResource(MR.strings.manga_cover)
    Column(Modifier.padding(top = if (banner != null) 12.dp else bar + INTRO_TOP)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = appLook.margin),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            appLook.cover(
                manga.asMangaCover(),
                manga.title,
                Modifier
                    .width(INTRO_COVER)
                    .onGloballyPositioned {
                        val scrolled = view.scrolled()
                        if (scrolled == Float.MAX_VALUE) return@onGloballyPositioned
                        view.frame = Rect(it.positionInRoot() + Offset(0f, scrolled), it.size.toSize())
                    }
                    .drawWithContent { if (!CoverFlights.hidesPage(manga.id)) drawContent() }
                    .semantics { contentDescription = coverLabel }
                    .clickable(
                        role = Role.Button,
                        onClick = story.actions.onCover,
                    ),
            )
            CopyBox(story, Modifier.weight(1f)) { about ->
                Column(
                    about.heightIn(min = INTRO_COVER),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val title = Modifier.aboutClick(story, Gesture.PAGE_TITLE) { story.actions.onCopy(manga.title) }
                    appLook.title(manga.title, title, onOneLine = false)
                    remember(manga.altTitles, manga.title) { manga.shownAltTitles.firstOrNull() }?.let { Quiet(it) }
                    Quiet(facts(story), maxLines = 3)
                    if (story.stands == SeriesStand.Kind.MIDDLE) PlaceLine(story)
                    if (story.stands == SeriesStand.Kind.FINISHED) {
                        story.model.tracks.firstNotNullOfOrNull { it.score }?.let {
                            Quiet(stringResource(MR.strings.neiro_story_your_score, it), color = lookColors.ink)
                        }
                    }
                }
            }
        }
        Numbers(story)
        Description(story, lines)
        Links(manga)
    }
}

/** How others like the series, in numbers: "87%" over "1.2K votes", and those who follow it. */
@Composable
private fun Numbers(story: Story) {
    val manga = story.manga
    val locale = appLocale()
    val rating = manga.shownRating
    val numbers = listOfNotNull(
        rating?.let {
            val votes = it.votes
            val label = if (votes != null && votes > 0) {
                val count = remember(votes, locale) { compactCount(votes.toLong(), locale) }
                pluralStringResource(MR.plurals.neiro_story_votes, votes, count)
            } else {
                stringResource(MR.strings.preview_rating)
            }
            percent(it.score, locale) to label
        },
    ) + statItems(manga.stats).map { compactCount(it.count, locale) to stringResource(it.label) }
    if (numbers.isEmpty()) return
    CopyBox(story) { about ->
        Row(
            about
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = appLook.margin)
                .padding(top = 14.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            numbers.forEach { (number, label) ->
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(
                        text = number,
                        style = appLook.fitted(MaterialTheme.typography.titleLarge, number),
                        maxLines = 1,
                    )
                    Quiet(label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Where else the series is: its trackers' pages and the links its source has. */
@Composable
private fun Links(manga: Manga) {
    val context = LocalContext.current
    val links = remember(manga.externalLinks, manga.trackers) {
        (manga.shownLinks + manga.shownTrackers).filter { it.url.isNotEmpty() }.distinctBy { it.url }
    }
    if (links.isEmpty()) return
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = appLook.margin - 12.dp),
    ) {
        links.forEach { Word("${it.label} ↗", { context.openInBrowser(it.url) }, Modifier.widthIn(max = 220.dp)) }
    }
}

/** "Chapter 63 · 40%" */
@Composable
private fun PlaceLine(story: Story) {
    val number = story.model.stand?.chapter?.let(::numberOf) ?: return
    val progress = progress(story.model.share, appLocale())
    val chapter = stringResource(MR.strings.display_mode_chapter, number)
    Quiet(listOfNotNull(chapter, progress).joinToString(" · "), color = lookColors.ink)
}

/** The first lines of what the series is about, its tags and what else its source says; a tap opens the rest. */
@Composable
private fun Description(story: Story, lines: Int) {
    val manga = story.manga
    val text = remember(manga.description) { plainDescription(manga.description) }
    val tags = manga.genre.orEmpty()
    val extra = manga.shownExtraInfo.take(EXTRA_LINES)
    if (text.isEmpty() && tags.isEmpty() && extra.isEmpty()) return
    CopyBox(story) { about ->
        Column(
            about.padding(horizontal = appLook.margin, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (text.isNotEmpty()) {
                Text(
                    text = text,
                    style = appLook.fitted(MaterialTheme.typography.bodyMedium, text),
                    maxLines = lines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (tags.isNotEmpty()) Quiet(tags.joinToString(" · "))
            extra.forEach { line ->
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(lookColors.mid)) { append("${line.label}  ") }
                        append(line.value)
                    },
                    style = appLook.fitted(MaterialTheme.typography.bodyMedium, line.label + line.value),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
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
        val text = whatComes(story)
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
        " · " + pluralStringResource(MR.plurals.neiro_uploads_groups, total, total)
    } else {
        coverage?.let { " " + stringResource(MR.strings.neiro_uploads_coverage, it.chapters, it.total) }.orEmpty() +
            " · " + pluralStringResource(MR.plurals.neiro_uploads_more_groups, total - 1, total - 1)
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
        Quiet(" · " + pluralStringResource(MR.plurals.neiro_story_filtered, count, count))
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
) = Text(
    text = text,
    modifier = modifier,
    color = color,
    style = appLook.fitted(style, text),
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)

private val INTRO_COVER = 132.dp
private val INTRO_TOP = 4.dp
private val BANNER_UNDER_BAR = 96.dp
private const val INTRO_LINES = 4
private const val PANE_LINES = 8
private const val EXTRA_LINES = 3

/** Where a cover lands on the page of a series before that has said so: [start] from the side, under the bar. */
internal fun Density.landing(start: Dp, statusBar: Dp, width: Int, isLtr: Boolean): Rect {
    val size = Size(INTRO_COVER.toPx(), INTRO_COVER.toPx() * 1.5f)
    val left = if (isLtr) start.toPx() else width - start.toPx() - size.width
    return Rect(Offset(left, (statusBar + BAR + INTRO_TOP).toPx()), size)
}
