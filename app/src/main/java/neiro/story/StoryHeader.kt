package neiro.story

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.util.system.openInBrowser
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ChromeReaderMode
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.CopyAll
import mihon.icons.materialsymbols.rounded.Image
import mihon.icons.materialsymbols.rounded.Link
import mihon.icons.materialsymbols.rounded.Person
import neiro.covers.copyCover
import neiro.gestures.Gesture
import neiro.home.HomeMenu
import neiro.home.HomeMenuItem
import neiro.look.HeaderTitle
import neiro.look.ListUnfolds
import neiro.look.LocalCoversFly
import neiro.look.appLook
import neiro.look.coverLands
import neiro.look.dotted
import neiro.look.lookColors
import neiro.look.rememberStill
import neiro.place.SeriesStand
import neiro.preview.appLocale
import neiro.preview.compactCount
import neiro.preview.contentRatingLabel
import neiro.preview.firstOf
import neiro.preview.percent
import neiro.preview.shownAltTitles
import neiro.preview.shownExtraInfo
import neiro.preview.shownLinks
import neiro.preview.shownRating
import neiro.preview.shownTrackers
import neiro.preview.statItems
import neiro.preview.statusText
import neiro.preview.translatedFrom
import neiro.preview.untracked
import neiro.track.UnderCover
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.model.legacyLang
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.text.BreakIterator
import kotlin.math.roundToInt

/** What the header says of a series, as written there; empty or null for what isn't known. */
@Immutable
private data class HeaderFacts(
    val title: String,
    val otherName: String?,
    val author: String?,
    /** "Ongoing · Moon Press ›" */
    val state: String,
    /** The one given it, once it is read to its end. */
    val score: String?,
    /** "87%" over "1.2K votes" */
    val numbers: List<Pair<String, String>>,
    val tags: String,
    /** "From Korean · Teen" */
    val origin: String,
    val extra: List<ExtraInfo>,
    val description: String,
    val links: List<ExternalLink>,
    val hasBanner: Boolean,
) {
    /** What there is, whatever it says: a refresh with new numbers changes them where they are. */
    val known: List<Any?>
        get() = listOf(
            title, hasBanner, otherName != null, author != null, numbers.size, tags.isEmpty(), origin.isEmpty(),
            extra.size, description.isEmpty(), links.isEmpty(),
        )
}

/** The series on its [banner][StoryBanner]: its cover, beside it all there is room for and the menu, which scroll with it. */
@Composable
internal fun StoryHeader(story: Story, isPane: Boolean) {
    val facts = headerFacts(story)
    val still = rememberStill()
    val clock = clockHeight()
    Box(Modifier.semantics { isTraversalGroup = true }) {
        // What comes in late takes its place without a jump
        AnimatedContent(
            targetState = facts,
            transitionSpec = {
                if (still) {
                    EnterTransition.None togetherWith ExitTransition.None using SizeTransform { _, _ -> snap() }
                } else {
                    fadeIn(tween(CHANGE_MS, delayMillis = LEAVE_MS / 2)) togetherWith fadeOut(tween(LEAVE_MS)) using
                        SizeTransform { _, _ -> tween(CHANGE_MS) }
                }
            },
            contentKey = HeaderFacts::known,
            label = "header",
        ) { shown ->
            Column(Modifier.padding(top = clock + COVER_TOP)) {
                HeaderText(story, shown, isPane, isIn = transition.targetState == EnterExitState.Visible)
                Box(story.view.across.lead) { Links(shown.links) }
            }
        }
        HeaderCover(story, Modifier.padding(start = appLook.margin, top = clock + COVER_TOP))
        // Mihon's toolbar has its own while selecting, and lies over the one under the clock
        AnimatedVisibility(
            visible = !isPane || !story.state.isAnySelected,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = if (isPane) clock + COVER_TOP else clock, end = MENU_SIDE)
                .offset { IntOffset(0, if (isPane) (story.view.menuAt - MENU.toPx() / 2).roundToInt() else 0) }
                // Never beside the bar's
                .graphicsLayer { alpha = 1f - story.view.bar.value }
                .semantics {
                    isTraversalGroup = true
                    // After the cover where it stands under the names
                    traversalIndex = if (isPane) -0.5f else -2f
                },
            enter = fadeIn(storyFade(BAR_MS)),
            exit = fadeOut(storyFade(BAR_MS)),
        ) {
            val ink = lookColors.ink
            val color = if (isPane) ink else lerp(ink, Color.White, bannerLight(story).value)
            CompositionLocalProvider(LocalContentColor provides color) { StoryMenu(story, isPane) }
        }
    }
}

@Composable
private fun HeaderCover(story: Story, modifier: Modifier) {
    val view = story.view
    val manga = story.manga
    val label = stringResource(MR.strings.manga_cover)
    CompositionLocalProvider(LocalCoversFly provides false) {
        appLook.cover(
            manga.asMangaCover(),
            manga.title,
            modifier
                .width(HEADER_COVER)
                .onGloballyPositioned {
                    val scrolled = view.scrolled()
                    if (scrolled == Float.MAX_VALUE) return@onGloballyPositioned
                    view.frame = Rect(it.positionInRoot() + Offset(0f, scrolled), it.size.toSize())
                }
                .coverLands(manga.id)
                // Read before what stands beside it
                .semantics {
                    contentDescription = label
                    traversalIndex = -1f
                }
                .clickable(role = Role.Button, onClick = story.actions.onCover),
        )
    }
}

@Composable
private fun headerFacts(story: Story): HeaderFacts {
    val manga = story.manga
    val locale = appLocale()
    val rating = manga.shownRating?.let {
        val votes = it.votes
        val label = if (votes != null && votes > 0) {
            val count = remember(votes, locale) { compactCount(votes.toLong(), locale) }
            pluralStringResource(MR.plurals.neiro_story_votes, votes, count)
        } else {
            stringResource(MR.strings.preview_rating)
        }
        percent(it.score, locale) to label
    }
    val stats = statItems(manga.stats).map { compactCount(it.count, locale) to stringResource(it.label) }
    val origin = listOfNotNull(
        translatedFrom(manga, story.state.source.legacyLang),
        manga.contentRating?.let { stringResource(contentRatingLabel(it)) },
    )
    return HeaderFacts(
        title = manga.title.ifBlank { stringResource(MR.strings.unknown_title) },
        otherName = remember(manga.altTitles, manga.title) { manga.shownAltTitles.firstOrNull() },
        author = manga.author?.let(::firstOf),
        state = listOfNotNull(statusText(manga.status), story.state.sourceName).dotted() + " ›",
        score = story.model.tracks.takeIf { story.stands == SeriesStand.Kind.FINISHED }
            ?.firstNotNullOfOrNull { it.score }
            ?.let { stringResource(MR.strings.neiro_story_your_score, it) },
        numbers = listOfNotNull(rating) + stats,
        tags = manga.genre.orEmpty().map(String::trim).filter(String::isNotEmpty).dotted(),
        origin = origin.dotted(),
        extra = manga.shownExtraInfo.take(EXTRA_LINES),
        description = remember(manga.description) { plainDescription(manga.description) },
        links = remember(manga.externalLinks, manga.trackers, story.model.linked) {
            manga.untracked(manga.shownLinks + manga.shownTrackers, story.model.linked)
                .filter { it.url.isNotEmpty() }
                .distinctBy { it.url }
        },
        hasBanner = story.banner != null,
    )
}

/** A part of the header that goes beside the cover where there is room, else [under] it. */
private class HeaderPart(
    /** What is over it beside the cover. */
    val gap: Dp,
    /** For one that can't be cut short. */
    val isWhole: Boolean = false,
    val under: @Composable () -> Unit,
    val beside: @Composable () -> Unit,
)

/**
 * What is known about the series: names and numbers beside the cover, what there is to read under it. A tap anywhere opens
 * About, and holding it what there is to copy. [isPane]: the menu stands at the end of the last line of the names, of those
 * that come [in][isIn].
 */
@Composable
private fun HeaderText(story: Story, facts: HeaderFacts, isPane: Boolean, isIn: Boolean) {
    val margin = appLook.margin
    var isMenuOpen by remember { mutableStateOf(false) }
    val openMenu = { isMenuOpen = true }
    val about = Modifier.aboutActions(story, openMenu)
    val parts = headerParts(facts, about)
    val texts = headerTexts(facts, isPane, about)
    val title = rememberHeaderTitle(facts.title)
    Layout(
        contents = listOf(
            {
                val copyTitle = { story.actions.onCopy(story.manga.title) }
                Spacer(title.modifier.aboutClick(story, Gesture.PAGE_TITLE, copyTitle))
            },
            { facts.otherName?.let { Quiet(it) } },
            {
                facts.author?.let { Quiet(it) }
                Quiet(facts.state)
            },
            { parts.forEach { it.beside() } },
            { UnderCover(story) },
            {
                parts.forEach { it.under() }
                texts.forEach { it() }
            },
            {
                Box {
                    HomeMenu(copyItems(story), isMenuOpen, title = MR.strings.copy) { isMenuOpen = false }
                }
            },
        ),
        modifier = Modifier.fillMaxWidth().aboutClick(story, Gesture.PAGE_DESCRIPTION, openMenu),
    ) { boxes, constraints ->
        val (titleBox, nameBox, stateBoxes, besideBoxes, trackingBox) = boxes
        val underBoxes = boxes[5]
        val menuBox = boxes.last()
        val width = constraints.maxWidth
        val start = (margin + HEADER_COVER + BESIDE_COVER).roundToPx()
        val beside = Constraints(maxWidth = (width - start - margin.roundToPx()).coerceAtLeast(0))
        val coverHeight = (HEADER_COVER * 1.5f).roundToPx()
        val gap = 8.dp.roundToPx()
        val from = when {
            facts.hasBanner -> UNDER_BANNER
            isPane -> 0.dp
            else -> UNDER_MENU
        }
        val room = HeaderRoom(coverHeight, from.roundToPx(), isLow = facts.hasBanner)

        val menuRoom = if (isPane) (MENU - margin).roundToPx() else 0
        val besideMenu = Constraints(maxWidth = (beside.maxWidth - menuRoom).coerceAtLeast(0))
        val state = stateBoxes.dropLast(1).map { it.measure(beside) } + stateBoxes.last().measure(besideMenu)
        val underTitle = 4.dp.roundToPx()
        val between = 2.dp.roundToPx()
        val fixed = underTitle + state.sumOf { it.height } + between * (state.size - 1)
        title.fit(this, beside.maxWidth, Int.MAX_VALUE, grows = false)
        val gaps = parts.map { it.gap.roundToPx() }
        val nameHeights = nameBox.map { it.minIntrinsicHeight(beside.maxWidth) + between }
        val fits = besideCover(
            room = room.height,
            used = fixed + title.height,
            parts = nameHeights + besideBoxes.mapIndexed { i, box ->
                val isTooWide = parts[i].isWhole && box.maxIntrinsicWidth(Constraints.Infinity) > beside.maxWidth
                if (isTooWide) null else gaps[i] + box.minIntrinsicHeight(beside.maxWidth)
            },
        )
        val name = nameBox.filterIndexed { i, _ -> fits[i] }.map { it.measure(beside) }
        val isBeside = fits.drop(nameBox.size)
        val besideParts = besideBoxes.mapIndexed { i, box -> if (isBeside[i]) box.measure(beside) else null }
        val others = fixed + name.sumOf { it.height + between } +
            besideParts.withIndex().sumOf { (i, part) -> if (part == null) 0 else gaps[i] + part.height }
        title.fit(this, beside.maxWidth, room.height - others, grows = true)
        val titlePart = titleBox.first().measure(Constraints.fixed(beside.maxWidth, title.height))
        val used = others + title.height

        val below = underBoxes.filterIndexed { i, _ -> i >= parts.size || !isBeside[i] }
            .map { it.measure(Constraints(maxWidth = width)) }
        val foot = room.foot(used)
        val tracking = trackingBox.map { it.measure(Constraints(maxWidth = width)) }
        val belowTop = foot + tracking.sumOf { it.height } + 12.dp.roundToPx()
        val end = if (below.isEmpty() &&
            tracking.isEmpty()
        ) {
            foot
        } else if (below.isEmpty()) {
            belowTop
        } else {
            belowTop + below.sumOf { it.height } +
                gap * (below.size - 1)
        }
        val menu = menuBox.first().measure(Constraints())
        // Links have room of their own over them
        layout(width, end + if (facts.links.isEmpty()) gap else 0) {
            var y = room.top(used)
            titlePart.placeRelative(start, y)
            y += title.height + underTitle
            (name + state).forEach {
                it.placeRelative(start, y)
                y += it.height + between
            }
            y -= between
            if (isPane && isIn) story.view.menuAt = y - state.last().height / 2f
            besideParts.forEachIndexed { i, part ->
                if (part == null) return@forEachIndexed
                part.placeRelative(start, y + gaps[i])
                y += gaps[i] + part.height
            }
            tracking.forEach { it.placeRelative(0, foot) }
            y = belowTop
            val unfolds = story.view.across
            below.forEach {
                if (unfolds.isMoving) {
                    it.placeRelativeWithLayer(0, y) { translationY = -unfolds.up(ListUnfolds.LEAD) }
                } else {
                    it.placeRelative(0, y)
                }
                y += it.height + gap
            }
            menu.placeRelative(start, foot)
        }
    }
}

/** What goes beside the cover after the names, in the order it is asked whether there is room. */
@Composable
private fun headerParts(facts: HeaderFacts, about: Modifier): List<HeaderPart> {
    val sides = Modifier.padding(horizontal = appLook.margin)
    return buildList {
        facts.score?.let { score ->
            add(
                HeaderPart(4.dp, under = {
                    Quiet(score, sides, lookColors.ink)
                }) { Quiet(score, color = lookColors.ink) },
            )
        }
        if (facts.numbers.isNotEmpty()) {
            val under = @Composable {
                Numbers(facts.numbers, about.fillMaxWidth().horizontalScroll(rememberScrollState()).then(sides))
            }
            add(HeaderPart(10.dp, isWhole = true, under) { Numbers(facts.numbers, about) })
        }
    }
}

/** What there is to read, always under the cover: beside it, it is a wall of words. About has what a phone leaves out. */
@Composable
private fun headerTexts(
    facts: HeaderFacts,
    isPane: Boolean,
    about: Modifier,
): List<@Composable () -> Unit> {
    val sides = Modifier.padding(horizontal = appLook.margin)
    return buildList {
        if (facts.tags.isNotEmpty()) add { Quiet(facts.tags, sides, maxLines = if (isPane) 2 else 1) }
        if (isPane) {
            if (facts.origin.isNotEmpty()) add { Quiet(facts.origin, sides) }
            facts.extra.forEach { line -> add { ExtraLine(line, sides) } }
        }
        if (facts.description.isNotEmpty()) {
            add { Description(facts.description, about.fillMaxWidth().then(sides), if (isPane) PANE_LINES else LINES) }
        }
    }
}

/** How others like the series, in numbers, and those who follow it. */
@Composable
private fun Numbers(numbers: List<Pair<String, String>>, modifier: Modifier) = Row(
    modifier,
    horizontalArrangement = Arrangement.spacedBy(20.dp),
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

/** "Year  2021" */
@Composable
private fun ExtraLine(line: ExtraInfo, modifier: Modifier = Modifier) = Text(
    text = buildAnnotatedString {
        withStyle(SpanStyle(lookColors.mid)) { append("${line.label}  ") }
        append(line.value)
    },
    modifier = modifier,
    style = appLook.fitted(MaterialTheme.typography.bodyMedium, line.label + line.value),
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
)

/** The first lines of what the series is about. */
@Composable
private fun Description(text: String, modifier: Modifier, lines: Int) = Text(
    text = text,
    modifier = modifier,
    style = appLook.fitted(MaterialTheme.typography.bodyMedium, text),
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
)

/** Where else the series is: the links its source has, and the trackers' pages it names. */
@Composable
private fun Links(links: List<ExternalLink>) {
    if (links.isEmpty()) return
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = appLook.margin - 12.dp),
    ) {
        links.forEach { Word("${it.label} ↗", { context.openInBrowser(it.url) }, Modifier.widthIn(max = 220.dp)) }
    }
}

/** The series' name as large as its room lets it be. The header sizes it while it lays the rest out. */
private class HeaderTitleText(
    private val text: String,
    private val title: HeaderTitle,
    private val sizes: TitleSizes,
    private val measurer: TextMeasurer,
) {
    private var layout: TextLayoutResult? by mutableStateOf(null)
    private val breaks = BreakIterator.getLineInstance().apply { setText(this@HeaderTitleText.text) }

    var height = 0
        private set

    val modifier = Modifier
        .semantics {
            heading()
            // Before the menu and the cover
            traversalIndex = -3f
            text = AnnotatedString(this@HeaderTitleText.text)
            getTextLayoutResult { results -> layout?.let(results::add) ?: false }
        }
        .drawBehind { layout?.let { drawText(it) } }

    fun fit(density: Density, width: Int, height: Int, grows: Boolean) {
        val room = Constraints(minWidth = width, maxWidth = width)
        fun at(size: Float, lines: Int = if (size > sizes.normal) GROWN_LINES else title.lines) = measurer.measure(
            text = text,
            style = title.style.copy(fontSize = size.sp),
            overflow = TextOverflow.Ellipsis,
            maxLines = lines,
            constraints = room,
            density = density,
        )

        // A name with a hyphen may be broken elsewhere than there, though its parts would fit
        fun TextLayoutResult.hasWords() = multiParagraph.minIntrinsicWidth <= width &&
            (0 until lineCount - 1).all { breaks.isBoundary(getLineEnd(it)) }
        val size = sizes.fit(grows, hasWords = { at(it).hasWords() }) {
            val set = at(it)
            set.hasWords() && !set.hasVisualOverflow && set.size.height <= height
        }
        val set = at(size)
        // Better all of a long name than a hole under what is left of it
        val lines = if (grows && set.hasVisualOverflow) height * set.lineCount / set.size.height else 0
        val shown = if (lines > set.lineCount) at(size, lines) else set
        this.height = shown.size.height
        if (grows) layout = shown
    }
}

@Composable
private fun rememberHeaderTitle(text: String): HeaderTitleText {
    val title = appLook.headerTitle(text)
    val floor = MaterialTheme.typography.bodyMedium.fontSize.value
    val measurer = rememberTextMeasurer(cacheSize = 16)
    return remember(text, title, floor, measurer) {
        val normal = title.style.fontSize.value
        val least = normal * 0.75f
        val sizes = TitleSizes(floor.coerceAtMost(least), least, normal, title.largest.value)
        HeaderTitleText(text, title, sizes, measurer)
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

/** What the header does, on a part a screen reader stops at by itself. A finger there is on all of the header. */
@Composable
private fun Modifier.aboutActions(story: Story, onHold: () -> Unit): Modifier {
    val open = stringResource(MR.strings.preview_about)
    val hold = stringResource(Gesture.PAGE_DESCRIPTION.does)
    return semantics(mergeDescendants = true) {
        onClick(open) {
            story.view.aboutOpen = true
            true
        }
        onLongClick(hold) {
            onHold()
            true
        }
    }
}

@Composable
private fun copyItems(story: Story): List<HomeMenuItem> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(story.manga, story.actions) {
        copied(story.manga).map { (label, icon, text) -> HomeMenuItem(label, icon) { story.actions.onCopy(text) } } +
            listOfNotNull(
                story.actions.onCopyLink?.let {
                    HomeMenuItem(MR.strings.neiro_copy_link, MaterialSymbols.Rounded.Link, it)
                },
                HomeMenuItem(MR.strings.neiro_copy_cover, MaterialSymbols.Rounded.Image) {
                    scope.launch { context.copyCover(story.manga) }
                },
            )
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

internal val HEADER_COVER = 132.dp
private val BESIDE_COVER = 16.dp

/** Where names start at the earliest, from the cover's top: clear of the menu, and of the foot of a banner in every look. */
private val UNDER_MENU = 44.dp
private val UNDER_BANNER = 84.dp
private const val LINES = 4
private const val PANE_LINES = 8
private const val EXTRA_LINES = 3

/** Of a title larger than usual. */
private const val GROWN_LINES = 3
internal const val CHANGE_MS = 220
private const val LEAVE_MS = 90

/** Where a cover lands on the page of a series before that has said so: [start] from the side. */
internal fun Density.landing(start: Dp, statusBar: Dp, width: Int, isLtr: Boolean): Rect {
    val size = Size(HEADER_COVER.toPx(), HEADER_COVER.toPx() * 1.5f)
    val left = if (isLtr) start.toPx() else width - start.toPx() - size.width
    return Rect(Offset(left, (statusBar + COVER_TOP).toPx()), size)
}
