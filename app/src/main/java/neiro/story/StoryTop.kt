package neiro.story

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import neiro.chapters.QuickChips
import neiro.downloads.rememberHiddenDownloads
import neiro.home.KeptPicture
import neiro.home.LoadedPicture
import neiro.home.SeriesStand
import neiro.home.movingCoverColors
import neiro.live.LiveSeries
import neiro.live.PlacePage
import neiro.live.chapterItems
import neiro.live.isSold
import neiro.look.CoverFlights
import neiro.look.PictureEdge
import neiro.look.appLook
import neiro.look.lookActive
import neiro.look.lookColors
import neiro.match.UnmatchedChips
import neiro.preview.BannerPicture
import neiro.preview.PlainCover
import neiro.preview.UPPER_PART
import neiro.preview.appLocale
import neiro.preview.firstOf
import neiro.preview.rememberBanner
import neiro.preview.scoreText
import neiro.preview.statusText
import neiro.preview.translatedFrom
import neiro.related.SeriesRelatedRow
import neiro.updates.SeriesUpdateNotice
import neiro.uploads.ChapterUploads
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.model.legacyLang
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlin.time.Clock
import android.graphics.Rect as WindowRect

/**
 * The page above the chapters: the page the series was left at, its name and what is to come; or, for a series not
 * started or read as a long strip, what it is about, and of the first its first chapter. [bar] is the height of what stands over the top; null where all
 * that stands beside the chapters ([StoryPane]).
 */
fun storyItems(list: LazyListScope, story: Story, bar: Dp?) = with(list) {
    var count = 0
    fun part(key: String, content: @Composable () -> Unit) {
        item(key = key, contentType = key) { content() }
        count++
    }
    if (bar == null) {
        // In the pane
    } else if (story.startsWithPage) {
        part("story-picture") { StoryPicture(story, bar) }
        part("story-name") { StoryName(story) }
    } else {
        part("story-about") { Column { StoryIntro(story, bar) } }
    }
    val opening = story.model.opening.takeIf { story.stands == SeriesStand.Kind.NOT_STARTED }
    if (opening != null || story.model.page == PlacePage.Ask) {
        part("story-jump") { ChaptersJump(story) }
    }
    if (opening != null) {
        val shown = story.openingState ?: LiveSeries.State.Loading
        chapterItems(opening, shown, story.manga, openWebView = { story.actions.onWebView?.invoke() })
        count += if (shown is LiveSeries.State.Ready) shown.pages.size + 1 else 1
    }
    part("story-facts") {
        Column {
            StoryFacts(story)
            if (bar != null) {
                PageTrouble(story)
                SeriesUpdateNotice(story.manga)
            }
        }
    }
    if (story.sheet.first.groupsOffered) part("story-groups") { GroupLine(story) }
    if (story.filtered > 0) part("story-filtered") { FilteredLine(story) }
    if (bar != null && story.isRead) {
        part("story-like-this") { LikeThis(story) }
    }
    part("story-chips") {
        Column {
            QuickChips(story.sheet, enabled = !story.state.isAnySelected)
            UnmatchedChips(story.state, enabled = !story.state.isAnySelected)
        }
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

/** The page's left side where the screen has room for two: the same top, and what the series is about under it. */
@Composable
fun StoryPane(story: Story, bar: Dp) {
    Column {
        if (story.startsWithPage) {
            Spacer(Modifier.height(bar))
            StoryPicture(story, bar = 0.dp, fixed = PANE_PICTURE)
            StoryName(story)
            Description(story, PANE_LINES)
        } else {
            StoryIntro(story, bar)
        }
        PageTrouble(story)
        SeriesUpdateNotice(story.manga)
        LikeThis(story)
    }
}

/**
 * The page the series is at, up to the top of the screen; its cover until that is there. A tap reads on. Without
 * either only the room of the [bar] over it.
 */
@Composable
private fun StoryPicture(story: Story, bar: Dp, fixed: Dp? = null) {
    if (story.model.page is PlacePage.None && story.manga.thumbnailUrl.isNullOrBlank()) {
        return Spacer(Modifier.height(bar))
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val under = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val height = fixed ?: when (story.stands) {
        SeriesStand.Kind.UP_TO_DATE -> UP_TO_DATE_PICTURE
        else -> pictureHeight(with(density) { window.height.toDp() } - under, density.fontScale)
    }
    val model = story.model
    val view = story.view
    val cover = movingCoverColors(story.manga.asMangaCover())
    val page = model.page
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .onGloballyPositioned {
                val scrolled = view.scrolled()
                val at = it.positionInRoot()
                if (scrolled != Float.MAX_VALUE) view.frame = Rect(at + Offset(0f, scrolled), it.size.toSize())
                val seen = it.boundsInWindow()
                view.window = WindowRect(seen.left.toInt(), seen.top.toInt(), seen.right.toInt(), seen.bottom.toInt())
                    .takeIf { rect -> rect.height() >= it.size.height * 0.98f }
            }
            .drawWithContent { if (!CoverFlights.hidesPage(story.manga.id)) drawContent() }
            .then(appLook.pictureEdge(PictureEdge.FOOT, model.share, cover.container))
            .clickable(onClickLabel = stringResource(MR.strings.neiro_home_continue), role = Role.Button) {
                model.read(context, view.window)
            },
    ) {
        Crossfade(
            page.takeIf {
                it is PlacePage.Kept || it is PlacePage.Live
            },
            animationSpec = tween(220),
            label = "page",
        ) {
            when (it) {
                is PlacePage.Kept -> KeptPicture(it.image, it.crop, Modifier.fillMaxSize())
                is PlacePage.Live -> LoadedPicture(it.image, Modifier.fillMaxSize())
                else -> PlainCover(
                    story.manga,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alignment = UPPER_PART,
                )
            }
        }
        if (page == PlacePage.Ask) {
            Button(onClick = { model.load(asked = true) }, modifier = Modifier.align(Alignment.Center)) {
                Text(stringResource(MR.strings.neiro_story_show_page))
            }
        }
    }
}

@Composable
private fun StoryName(story: Story) {
    Column(
        Modifier
            .fillMaxWidth()
            .aboutClick(story)
            .padding(horizontal = appLook.margin)
            .padding(top = 12.dp, bottom = 4.dp),
    ) {
        appLook.title(story.manga.title, Modifier)
        Quiet(facts(story), Modifier.padding(top = 2.dp))
    }
}

/** Opens About; held, copies the name. */
@Composable
private fun Modifier.aboutClick(story: Story): Modifier = combinedClickable(
    onClickLabel = stringResource(MR.strings.preview_about),
    onLongClickLabel = stringResource(MR.strings.action_copy_to_clipboard),
    onLongClick = { story.actions.onCopy(story.manga.title) },
    onClick = { story.view.aboutOpen = true },
)

/** "Nila Harrow · Ongoing · 87% · Moon Press · From Korean ›"; the score while it helps choosing. */
@Composable
private fun facts(story: Story): String = listOfNotNull(
    story.manga.author?.let(::firstOf),
    statusText(story.manga.status),
    if (story.stands == SeriesStand.Kind.NOT_STARTED) scoreText(story.manga) else null,
    story.state.sourceName,
    translatedFrom(story.manga, story.state.source.legacyLang),
).joinToString(" · ") + " ›"

/** The cover and what the series is about; its banner over that where no page is to come or it isn't there yet. */
@Composable
private fun StoryIntro(story: Story, bar: Dp) {
    val view = story.view
    val hasNoPage = story.stands == SeriesStand.Kind.NOT_STARTED || !story.model.isPaged(story.manga)
    val banner = if (hasNoPage) rememberBanner(story.manga) else null
    if (banner != null) {
        val color = movingCoverColors(story.manga.asMangaCover()).container
        val edge = appLook.pictureEdge(PictureEdge.FOOT, story.model.share, color)
        BannerPicture(banner, Modifier.fillMaxWidth().height(bar + BANNER_UNDER_BAR).then(edge))
    }
    Column(Modifier.padding(top = if (banner != null) 12.dp else bar + 4.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = appLook.margin),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            appLook.cover(
                story.manga.asMangaCover(),
                story.manga.title,
                Modifier
                    .width(INTRO_COVER)
                    .onGloballyPositioned {
                        val scrolled = view.scrolled()
                        if (scrolled == Float.MAX_VALUE) return@onGloballyPositioned
                        view.frame = Rect(it.positionInRoot() + Offset(0f, scrolled), it.size.toSize())
                    }
                    .drawWithContent { if (!CoverFlights.hidesPage(story.manga.id)) drawContent() }
                    .clickable(
                        onClickLabel = stringResource(MR.strings.manga_cover),
                        role = Role.Button,
                        onClick = story.actions.onCover,
                    ),
            )
            Column(
                Modifier.weight(1f).heightIn(min = INTRO_COVER).aboutClick(story),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                appLook.title(story.manga.title, Modifier)
                Quiet(facts(story), maxLines = 3)
                if (story.stands == SeriesStand.Kind.MIDDLE) PlaceLine(story)
                if (story.stands == SeriesStand.Kind.FINISHED) {
                    story.model.tracks.firstNotNullOfOrNull { it.score }?.let {
                        Quiet(stringResource(MR.strings.neiro_story_your_score, it), color = lookColors.ink)
                    }
                }
            }
        }
        Description(story, INTRO_LINES)
    }
}

/** "Chapter 63 · 40%" */
@Composable
private fun PlaceLine(story: Story) {
    val number = story.model.stand?.chapter?.let(::numberOf) ?: return
    val percent = (story.model.share * 100).roundToInt().takeIf { it in 1..99 }
    val chapter = stringResource(MR.strings.display_mode_chapter, number)
    Quiet(listOfNotNull(chapter, percent?.let { "$it%" }).joinToString(" · "), color = lookColors.ink)
}

/** The first lines of what the series is about, and its tags; a tap opens the rest. */
@Composable
private fun Description(story: Story, lines: Int) {
    val manga = story.manga
    val text = manga.description?.trim().orEmpty()
    val tags = manga.genre.orEmpty()
    if (text.isEmpty() && tags.isEmpty()) return
    Column(
        Modifier
            .fillMaxWidth()
            .aboutClick(story)
            .padding(horizontal = appLook.margin, vertical = 10.dp),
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
    }
}

/** "41 chapters", over the first one, which leads past it. */
@Composable
private fun ChaptersJump(story: Story) {
    val count = story.state.processedChapters.size
    Row(Modifier.fillMaxWidth().padding(horizontal = appLook.margin - 12.dp)) {
        TextButton(onClick = story::goToChapters) {
            Text(pluralStringResource(MR.plurals.manga_num_chapters, count, count) + " ›")
        }
        if (story.model.page == PlacePage.Ask) {
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { story.model.load(asked = true) }) {
                Text(stringResource(MR.strings.neiro_story_show_page))
            }
        }
    }
}

/** How much is to come, and the filters. */
@Composable
private fun StoryFacts(story: Story) {
    val state = story.state
    Row(
        Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - 12.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text = whatComes(story)
        Text(
            text = text,
            style = appLook.fitted(MaterialTheme.typography.titleMedium, text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val hidden = rememberHiddenDownloads(state)
        Quiet(
            text = when (hidden) {
                0 -> ""
                else -> " · " + pluralStringResource(MR.plurals.neiro_downloads_hidden, hidden, hidden)
            },
            modifier = Modifier.weight(1f),
        )
        OrderWord(story)
        Word(
            text = stringResource(MR.strings.action_filter),
            color = if (state.filterActive) lookActive() ?: MaterialTheme.colorScheme.primary else lookColors.ink,
            enabled = !state.isAnySelected,
            onClick = story.actions.onFilter,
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
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !story.state.isAnySelected, role = Role.Button) { story.view.groups = GroupsAt(null) }
            .heightIn(min = 40.dp)
            .padding(horizontal = appLook.margin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = appLook.fitted(MaterialTheme.typography.titleSmall, name),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Quiet("$rest ›", Modifier.weight(1f, fill = false))
    }
}

/** "12 filtered · Clear": the chapters the series' own filters hide. */
@Composable
private fun FilteredLine(story: Story) = Row(
    Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val count = story.filtered
    Quiet(pluralStringResource(MR.plurals.neiro_story_filtered, count, count), Modifier.weight(1f))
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
        .heightIn(min = 44.dp)
        .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
) {
    Text(text, color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1)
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
            val listed = story.state.processedChapters.mapTo(HashSet()) { it.id }
            stringResource(MR.strings.neiro_story_next, stand.ahead.count { it.id in listed })
        }
        SeriesStand.Kind.UP_TO_DATE -> {
            val next = story.nextUpdate?.let { nextDay(it.toEpochMilliseconds()) } ?: return total
            stringResource(MR.strings.neiro_story_next_around, next)
        }
        else -> total
    }
}

/** The weekday within a week, else the date; null once it has passed. */
@Composable
internal fun nextDay(at: Long): String? {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(LocalDate.now(zone), date)
    if (days < 0) return null
    return DateTimeFormatter.ofPattern(if (days < 7) "EEEE" else "d MMM", appLocale()).format(date)
}

/** One line where the page couldn't be loaded, with the way on. */
@Composable
private fun PageTrouble(story: Story) {
    val page = story.model.page as? PlacePage.None ?: return
    if (!story.startsWithPage || (page.error == null && !page.offline)) return
    val locked = story.model.stand?.chapter?.isSold(Clock.System.now()) == true
    val onWebView = story.actions.onWebView
    Row(
        Modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Quiet(
            stringResource(
                when {
                    page.offline -> MR.strings.neiro_story_offline
                    locked -> MR.strings.neiro_view_locked
                    else -> MR.strings.neiro_live_failed
                },
            ),
            Modifier.weight(1f),
        )
        if (locked && onWebView != null) {
            Word(stringResource(MR.strings.action_open_in_web_view), onWebView)
        } else {
            Word(stringResource(MR.strings.action_retry), { story.model.load(asked = true) })
        }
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

private val UP_TO_DATE_PICTURE = 210.dp
private val PANE_PICTURE = 280.dp
private val INTRO_COVER = 132.dp
private val BANNER_UNDER_BAR = 96.dp
private const val INTRO_LINES = 4
private const val PANE_LINES = 8
