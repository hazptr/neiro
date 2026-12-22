package neiro.preview

import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.size.Precision
import coil3.toBitmap
import dev.icerock.moko.resources.PluralsResource
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.getNameForMangaInfo
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.rounded.Group
import mihon.icons.materialsymbols.rounded.HourglassEmpty
import mihon.icons.materialsymbols.rounded.Info
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Sync
import mihon.icons.materialsymbols.roundedfilled.Favorite
import mihon.icons.materialsymbols.roundedfilled.Star
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.Warning
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.model.legacyLang
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.clickableNoIndication
import java.util.Locale
import kotlin.math.ceil
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The phone's series header as list items: the overview (cover, title, other titles, author · status · source,
 * content rating · language, numbers), Mihon's four actions as tiles, the description and the row
 * that opens the About sheet. The cover itself is drawn by [SeriesHeaderOverlay], which moves it into the top bar.
 * [list] is the receiver (a plain parameter, so Mihon's screen can call it by its full name).
 */
fun seriesHeaderItems(
    list: LazyListScope,
    header: SeriesHeaderState,
    state: MangaViewModel.State.Success,
    appBarPadding: Dp,
    nextUpdate: Instant?,
    onCoverClick: () -> Unit,
    doSearch: (query: String, global: Boolean) -> Unit,
    onAddToLibraryClicked: () -> Unit,
    onEditCategory: (() -> Unit)?,
    onEditIntervalClicked: (() -> Unit)?,
    onTrackingClicked: () -> Unit,
    onWebViewClicked: (() -> Unit)?,
    onWebViewLongClicked: (() -> Unit)?,
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
    onEditNotes: () -> Unit,
) = with(list) {
    val manga = state.manga
    val fill = header.fill
    // Held back while loading, so the facts come in with the details
    val showFacts = !fill.loading
    val openAbout = { header.aboutOpen = true }
    item(key = "neiro-series-overview", contentType = "neiro-series-overview") {
        SeriesOverview(
            header, fill, manga, showFacts, state.source, appBarPadding, onCoverClick, doSearch, openAbout, onTagSearch,
            onCopyTag,
        )
    }
    item(key = "neiro-series-actions", contentType = "neiro-series-actions") {
        SeriesActionTiles(
            manga = manga,
            trackingCount = state.trackingCount,
            nextUpdate = nextUpdate,
            onAddToLibraryClicked = onAddToLibraryClicked,
            onEditCategory = onEditCategory,
            onEditIntervalClicked = onEditIntervalClicked,
            onTrackingClicked = onTrackingClicked,
            onWebViewClicked = onWebViewClicked,
            onWebViewLongClicked = onWebViewLongClicked,
        )
    }
    item(key = "neiro-series-update", contentType = "neiro-series-update") {
        neiro.updates.SeriesUpdateNotice(manga)
    }
    // Also while loading, for the skeletons, and a moment after, so the ones left without content can fade out
    if (hasDescription(manga) || fill.holdsSlots) {
        item(key = "neiro-series-description", contentType = "neiro-series-description") {
            DescriptionSlot(fill, manga, state.isFromSource, onEditNotes)
        }
    }
    if (showFacts && hasDetails(manga)) {
        item(key = "neiro-series-details", contentType = "neiro-series-details") {
            Box(Modifier.fillIn(fill, SeriesFill.SLOT_DETAILS, grow = true)) { SeriesDetailsRow(manga, openAbout) }
        }
    }
    // Only once there are titles, easing in; an empty answer leaves the list as it was
    val related = header.related
    if (related.isNotEmpty()) {
        item(key = "neiro-series-related", contentType = "neiro-series-related") {
            neiro.related.SeriesRelatedRow(manga.id, related, Modifier.animateItem())
        }
    }
}

/**
 * The tablet's info pane: the same parts as [seriesHeaderItems] in one column (the pane scrolls on its own, so
 * nothing collapses), with the cover in place and its own About sheet.
 */
@Composable
fun SeriesInfoPane(
    state: MangaViewModel.State.Success,
    appBarPadding: Dp,
    nextUpdate: Instant?,
    onCoverClick: () -> Unit,
    doSearch: (query: String, global: Boolean) -> Unit,
    onAddToLibraryClicked: () -> Unit,
    onEditCategory: (() -> Unit)?,
    onEditIntervalClicked: (() -> Unit)?,
    onTrackingClicked: () -> Unit,
    onWebViewClicked: (() -> Unit)?,
    onWebViewLongClicked: (() -> Unit)?,
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
    onEditNotes: () -> Unit,
) {
    val manga = state.manga
    val related by neiro.related.rememberSeriesRelated(state)
    val fill = rememberSeriesFill(state)
    val showFacts = !fill.loading
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    val openAbout = { aboutOpen = true }
    var heroBottom by remember { mutableIntStateOf(0) }
    val barPx = with(LocalDensity.current) { appBarPadding.toPx() }
    PaneWithRefreshLine(fill, { heroBottom.toFloat() }, barPx) {
        Column {
            Box(Modifier.onSizeChanged { heroBottom = it.height }) {
                SeriesOverview(
                    null, fill, manga, showFacts, state.source, appBarPadding, onCoverClick, doSearch, openAbout,
                    onTagSearch, onCopyTag,
                )
            }
            SeriesActionTiles(
                manga = manga,
                trackingCount = state.trackingCount,
                nextUpdate = nextUpdate,
                onAddToLibraryClicked = onAddToLibraryClicked,
                onEditCategory = onEditCategory,
                onEditIntervalClicked = onEditIntervalClicked,
                onTrackingClicked = onTrackingClicked,
                onWebViewClicked = onWebViewClicked,
                onWebViewLongClicked = onWebViewLongClicked,
            )
            neiro.updates.SeriesUpdateNotice(manga)
            if (hasDescription(manga) || fill.holdsSlots) {
                // The pane has the room: open, as Mihon's tablet layout does
                DescriptionSlot(fill, manga, defaultExpanded = true, onEditNotes)
            }
            if (showFacts && hasDetails(manga)) {
                Box(Modifier.fillIn(fill, SeriesFill.SLOT_DETAILS, grow = true)) { SeriesDetailsRow(manga, openAbout) }
            }
            AnimatedVisibility(visible = related.isNotEmpty(), enter = fadeIn() + expandVertically()) {
                neiro.related.SeriesRelatedRow(manga.id, related)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (aboutOpen) {
        SeriesAboutSheet(manga, state.source, onTagSearch, onCopyTag) { aboutOpen = false }
    }
    neiro.related.RelatedTitlesSheetHost(manga, state.source)
}

/** [header]: the phone's collapse state, which also means the cover is drawn by the overlay; null on tablets. */
@Composable
private fun SeriesOverview(
    header: SeriesHeaderState?,
    fill: SeriesFill,
    manga: Manga,
    /** Whether the source's facts show yet: held back while loading. */
    showFacts: Boolean,
    source: Source,
    appBarPadding: Dp,
    onCoverClick: () -> Unit,
    doSearch: (query: String, global: Boolean) -> Unit,
    onOpenAbout: () -> Unit,
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
) {
    val context = LocalContext.current
    val barPx = with(LocalDensity.current) { appBarPadding.toPx() }
    Box(
        Modifier
            .fillMaxWidth()
            .restBounds(header) {
                header?.barBottom = it.top + barPx
                header?.heroBottom = it.bottom
            },
    ) {
        Backdrop(manga, manga.shownBanner.takeIf { showFacts }, source, Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = appBarPadding + if (header == null) 16.dp else 0.dp, bottom = 16.dp)
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val coverShape = RoundedCornerShape(HERO_COVER_CORNER)
            val coverLabel = stringResource(MR.strings.manga_cover)
            if (header != null) {
                // Its place and touch target; the overlay draws it, so it can travel into the top bar
                Box(
                    Modifier
                        .size(HERO_COVER_WIDTH, HERO_COVER_WIDTH / COVER_RATIO)
                        .restBounds(header) { header.cover = it }
                        .clip(coverShape)
                        .clickable(role = Role.Button, onClickLabel = coverLabel, onClick = onCoverClick),
                )
            } else {
                SeriesCover(
                    manga = manga,
                    modifier = Modifier
                        .widthIn(max = TABLET_COVER_WIDTH)
                        .fillMaxWidth(0.6f),
                    contentDescription = coverLabel,
                    shape = coverShape,
                    onClick = onCoverClick,
                )
            }
            Spacer(Modifier.height(16.dp))
            val title = manga.title
            Text(
                text = title.ifBlank { stringResource(MR.strings.unknown_title) },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { header?.titleLine = it.getLineBottom(0) },
                modifier = Modifier
                    .restBounds(header) {
                        header?.titleTop = it.top
                        header?.titleHeight = it.height
                    }
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        if (header != null) alpha = 1f - header.under(header.titleTop, header.titleHeight)
                    }
                    .clickableNoIndication(
                        onLongClick = { if (title.isNotBlank()) context.copyToClipboard(title, title) },
                        onClick = { if (title.isNotBlank()) doSearch(title, true) },
                    ),
            )
            Column(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .restBounds(header) { header?.linesBottom = it.bottom }
                    .then(if (fill.animatesSize) Modifier.animateContentSize(fill.sizeSpec) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                manga.shownAltTitles.takeIf { showFacts && it.isNotEmpty() }?.let { titles ->
                    Crossfade(
                        targetState = titles,
                        modifier = Modifier
                            .fillIn(fill, SeriesFill.SLOT_ALT_TITLES)
                            .fadeUnderBar(header)
                            .dimWhileRefreshing(fill),
                        animationSpec = fill.crossfadeSpec(),
                        label = "other titles",
                    ) { AltTitlesLine(it, onOpenAbout, Modifier) }
                }
                val author = manga.author?.takeIf { it.isNotBlank() }
                val artist = manga.artist?.takeIf { it.isNotBlank() && it != manga.author }
                FillSlot(
                    fill = fill,
                    slot = SeriesFill.SLOT_AUTHOR,
                    skeleton = { LineSkeleton(fill, it, AUTHOR_SKELETON_WIDTH) },
                    modifier = Modifier.fadeUnderBar(header).dimWhileRefreshing(fill),
                    alignment = Alignment.TopCenter,
                ) {
                    Crossfade(
                        targetState = Triple(author, artist, manga.status),
                        animationSpec = fill.crossfadeSpec(),
                        label = "author",
                    ) { (shownAuthor, shownArtist, status) ->
                        AuthorLine(shownAuthor, shownArtist, status, source, doSearch)
                    }
                }
                if (showFacts) {
                    RatingLanguageLine(
                        manga = manga,
                        source = source,
                        fill = fill,
                        modifier = Modifier
                            .fillIn(fill, SeriesFill.SLOT_RATING_LANGUAGE)
                            .fadeUnderBar(header)
                            .dimWhileRefreshing(fill),
                    )
                }
                if (!manga.genre.isNullOrEmpty() || fill.holdsSlots) {
                    GenresSlot(
                        fill = fill,
                        genres = manga.genre.orEmpty(),
                        onTagSearch = onTagSearch,
                        onCopyTag = onCopyTag,
                        modifier = Modifier.fadeUnderBar(header).dimWhileRefreshing(fill),
                    )
                }
                if (showFacts) {
                    NumbersRow(
                        manga = manga,
                        fill = fill,
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .fillIn(fill, SeriesFill.SLOT_NUMBERS)
                            .fadeUnderBar(header)
                            .dimWhileRefreshing(fill),
                    )
                }
            }
        }
    }
}

/**
 * The cover, blurred and fading into the background, with the source's banner over it when it has one. The blur is
 * done once on a small decode ([BackdropBlur]) and drawn large with bilinear filtering: a RenderEffect blur would be
 * redrawn on every scrolled frame (and does nothing before Android 12).
 */
@Composable
private fun Backdrop(manga: Manga, banner: String?, source: Source, modifier: Modifier) {
    val context = LocalContext.current
    val background = MaterialTheme.colorScheme.background
    val gradient = remember(background) {
        Brush.verticalGradient(listOf(background.copy(alpha = 0.25f), background.copy(alpha = 0.65f), background))
    }
    val backdropKey = "neiro-backdrop;${manga.id};${manga.thumbnailUrl};${manga.coverLastModified}"
    // Drawn from memory straight away, so rebuilding the header or a refreshed cover never blanks it; a new one
    // replaces it once decoded
    var bitmap by remember(manga.id) { mutableStateOf(shownBackdrops[manga.id]?.second) }
    LaunchedEffect(backdropKey) {
        shownBackdrops[manga.id]?.takeIf { it.first == backdropKey }?.let {
            bitmap = it.second
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context)
            .data(manga)
            .size(BACKDROP_WIDTH_PX, BACKDROP_HEIGHT_PX)
            .precision(Precision.EXACT)
            .allowHardware(false)
            .transformations(BackdropBlur(radius = 3))
            // Its own entry: the memory cache would otherwise hand back the full-size cover
            .memoryCacheKey(backdropKey)
            .build()
        val image = (context.imageLoader.execute(request) as? SuccessResult)?.image ?: return@LaunchedEffect
        val decoded = image.toBitmap().asImageBitmap()
        shownBackdrops.put(manga.id, backdropKey to decoded)
        bitmap = decoded
    }
    bitmap?.let {
        Image(
            bitmap = it,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Low,
            alpha = 0.7f,
            modifier = modifier.drawWithContent {
                drawContent()
                drawRect(brush = gradient)
            },
        )
    }
    PreviewBackdrop(banner, source, modifier)
}

// Per series, outliving the header item, which the list drops and recreates
private val shownBackdrops = LruCache<Long, Pair<String, ImageBitmap>>(16)

private const val BACKDROP_WIDTH_PX = 60
private const val BACKDROP_HEIGHT_PX = 90

/** `A · B +4 ›`: the first two other titles; the rest are in the About sheet. */
@Composable
private fun AltTitlesLine(titles: List<String>, onOpenAbout: () -> Unit, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodyMedium
    // Read in the same measure pass: the text's own width is its full constraint once it ellipsizes
    val textLayout = remember { arrayOfNulls<TextLayoutResult>(1) }
    Layout(
        content = {
            Text(
                text = titles.take(2).joinToString(" · "),
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { textLayout[0] = it },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (titles.size > 2) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(MR.strings.preview_more_count, titles.size - 2),
                        style = style,
                        color = color,
                        maxLines = 1,
                    )
                }
                Icon(
                    imageVector = MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                    contentDescription = stringResource(MR.strings.preview_other_titles),
                    tint = color,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        modifier = modifier.clickableNoIndication(onClick = onOpenAbout),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val suffix = measurables[1].measure(loose)
        val text = measurables[0].measure(loose.copy(maxWidth = (loose.maxWidth - suffix.width).coerceAtLeast(0)))
        // The drawn glyphs only, so the suffix follows the ellipsis directly, and the pair centres as one
        val line = textLayout[0]
        val left = line?.getLineLeft(0)?.toInt() ?: 0
        val shown = line?.let { ceil(it.getLineRight(0)).toInt() - left }?.coerceIn(0, text.width) ?: text.width
        val height = maxOf(text.height, suffix.height)
        layout(shown + suffix.width, height) {
            val textY = (height - text.height) / 2
            val suffixY = (height - suffix.height) / 2
            if (layoutDirection == LayoutDirection.Rtl) {
                suffix.place(0, suffixY)
                text.place(suffix.width - left, textY)
            } else {
                text.place(-left, textY)
                suffix.place(shown, suffixY)
            }
        }
    }
}

/** Author (and [artist], already left out when the same) · status · source, with Mihon's searches and copies. */
@Composable
private fun AuthorLine(
    author: String?,
    artist: String?,
    status: MangaStatus,
    source: Source,
    doSearch: (query: String, global: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodyMedium
    val status = statusText(status)
    // Author and artist each search and copy themselves, as in Mihon's header
    val person = @Composable { name: String ->
        Text(
            text = name,
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickableNoIndication(
                onLongClick = { context.copyToClipboard(name, name) },
                onClick = { doSearch(name, true) },
            ),
        )
    }
    // Wraps part by part rather than cutting the source name off behind a long author list
    DotLine(
        modifier = modifier,
        parts = listOfNotNull(
            author?.let { @Composable { person(it) } },
            artist?.let { @Composable { person(it) } },
            status?.let { @Composable { Text(text = it, style = style, color = color, maxLines = 1) } },
            @Composable {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (source is StubSource) {
                        Icon(
                            imageVector = MaterialSymbols.RoundedFilled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(16.dp),
                        )
                    }
                    Text(
                        text = remember(source) { source.getNameForMangaInfo(context.appGraph.sourcePreferences) },
                        style = style,
                        color = color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickableNoIndication { doSearch(source.query(), false) },
                    )
                }
            },
        ),
    )
}

/**
 * [parts] centred on as many lines as they need, ` · ` between neighbours on the same line only, so a wrapped line
 * never starts or ends with a dot.
 */
@Composable
private fun DotLine(parts: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Layout(
        modifier = modifier,
        content = {
            parts.forEachIndexed { index, part ->
                if (index > 0) Dot(color)
                part()
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val dots = measurables.filterIndexed { i, _ -> i % 2 == 1 }.map { it.measure(loose) }
        val dotWidth = dots.maxOfOrNull { it.width } ?: 0
        val items = measurables.filterIndexed { i, _ -> i % 2 == 0 }.map { it.measure(loose) }
        // Break into lines: a part joins the line when it fits there with its dot
        val lines = mutableListOf(mutableListOf<Int>())
        var width = 0
        items.forEachIndexed { i, item ->
            val line = lines.last()
            val needed = if (line.isEmpty()) item.width else width + dotWidth + item.width
            if (line.isEmpty() || needed <= constraints.maxWidth) {
                line += i
                width = needed
            } else {
                lines += mutableListOf(i)
                width = item.width
            }
        }
        val lineHeights = lines.map { line -> line.maxOf { items[it].height } }
        val layoutWidth = constraints.maxWidth.takeIf { it != Constraints.Infinity }
            ?: lines.maxOf { line -> line.sumOf { items[it].width } + dotWidth * (line.size - 1) }
        layout(layoutWidth, lineHeights.sum()) {
            var y = 0
            lines.forEachIndexed { l, line ->
                val lineWidth = line.sumOf { items[it].width } + dotWidth * (line.size - 1)
                var x = ((layoutWidth - lineWidth) / 2).coerceAtLeast(0)
                line.forEachIndexed { k, i ->
                    if (k > 0) {
                        val dot = dots[i - 1]
                        dot.placeRelative(x, y + (lineHeights[l] - dot.height) / 2)
                        x += dotWidth
                    }
                    val item = items[i]
                    item.placeRelative(x, y + (lineHeights[l] - item.height) / 2)
                    x += item.width
                }
                y += lineHeights[l]
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Text(text = " · ", style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1)
}

private fun Source.query(): String = """src:"$name" lang:$legacyLang""".takeIf { name.isNotBlank() } ?: "srcid:$id"

/** The status label; null for Unknown, which says nothing. */
@Composable
internal fun statusText(status: MangaStatus): String? = when (status) {
    MangaStatus.Unknown -> null
    MangaStatus.Ongoing -> stringResource(MR.strings.ongoing)
    MangaStatus.Completed -> stringResource(MR.strings.completed)
    MangaStatus.Licensed -> stringResource(MR.strings.licensed)
    MangaStatus.PublishingFinished -> stringResource(MR.strings.publishing_finished)
    MangaStatus.Cancelled -> stringResource(MR.strings.cancelled)
    MangaStatus.OnHiatus -> stringResource(MR.strings.on_hiatus)
    MangaStatus.Dropped -> stringResource(MR.strings.dropped)
    MangaStatus.Upcoming -> stringResource(MR.strings.upcoming)
}

/** The content-rating chip, then the language; nothing when the source sets neither. */
@Composable
private fun RatingLanguageLine(manga: Manga, source: Source, fill: SeriesFill, modifier: Modifier) {
    val locale = appLocale()
    val language = remember(manga.originalLanguage, manga.language, source.id, locale) {
        shownLanguage(manga, source, locale)
    }
    val content = manga.contentRating
    if (content == null && language == null) return
    Crossfade(
        targetState = content to language,
        modifier = modifier,
        animationSpec = fill.crossfadeSpec(),
        label = "content rating",
    ) { (shownContent, shownLanguage) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            shownContent?.let { ContentRatingChip(it) }
            if (shownContent != null && shownLanguage != null) Dot(MaterialTheme.colorScheme.onSurfaceVariant)
            shownLanguage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The original publication's language, else the one the source serves; null for none or a non-language tag. */
internal fun shownLanguage(manga: Manga, source: Source, locale: Locale): String? =
    (manga.shownOriginalLanguage ?: manga.shownLanguage ?: runCatching { source.language }.getOrNull())
        ?.takeIf { it.isNotBlank() && it !in NO_LANGUAGE }
        ?.let { languageName(it, locale) }

internal fun contentRatingLabel(rating: ContentRating): StringResource = when (rating) {
    ContentRating.Everyone -> MR.strings.preview_content_everyone
    ContentRating.Teen -> MR.strings.preview_content_teen
    ContentRating.Mature -> MR.strings.preview_content_mature
    ContentRating.Adults -> MR.strings.preview_content_adults
}

@Composable
private fun ContentRatingChip(rating: ContentRating) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (rating) {
        ContentRating.Mature -> colors.tertiaryContainer to colors.onTertiaryContainer
        ContentRating.Adults -> colors.errorContainer to colors.onErrorContainer
        ContentRating.Everyone, ContentRating.Teen -> colors.surfaceContainerHighest to colors.onSurfaceVariant
    }
    Text(
        text = stringResource(contentRatingLabel(rating)),
        style = MaterialTheme.typography.labelMedium,
        color = content,
        maxLines = 1,
        modifier = Modifier
            .background(container, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

internal class StatItem(
    val icon: ImageVector,
    val count: Long,
    val spoken: PluralsResource,
    val label: StringResource,
)

/** Views, likes and followers, those the source sets, in that order. */
internal fun statItems(stats: MangaStats): List<StatItem> = listOfNotNull(
    stats.views?.let {
        StatItem(
            MaterialSymbols.RoundedFilled.Visibility,
            it,
            MR.plurals.preview_stats_views,
            MR.strings.preview_views,
        )
    },
    stats.likes?.let {
        StatItem(MaterialSymbols.Rounded.Favorite, it, MR.plurals.preview_stats_likes, MR.strings.preview_likes)
    },
    stats.followers?.let {
        StatItem(
            MaterialSymbols.Rounded.Group,
            it,
            MR.plurals.preview_stats_followers,
            MR.strings.preview_followers,
        )
    },
)

/**
 * ★ rating (votes), then each count with its icon. The rating and counts count up when the row first appears during
 * the fill, and on from their old value when they change.
 */
@Composable
private fun NumbersRow(manga: Manga, fill: SeriesFill, modifier: Modifier) {
    val rating = manga.rating
    val stats = remember(manga.stats) { statItems(manga.stats) }
    if (rating == null && stats.isEmpty()) return
    val locale = appLocale()
    val valueStyle = MaterialTheme.typography.titleMedium
    val countUp = remember { fill.revealsNew }
    val countDelay = remember { fill.delayFor(SeriesFill.SLOT_NUMBERS) }
    val ratingFormat = remember(locale) { ratingFormat(locale) }
    val compactFormat = remember(locale) { compactFormat(locale) }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        rating?.let {
            val value = ratingValue(it.score, locale)
            val count = it.votes?.let { votes -> remember(votes, locale) { compactCount(votes.toLong(), locale) } }
            val votes = it.votes?.let { votes ->
                pluralStringResource(MR.plurals.preview_rating_votes, votes, count.orEmpty())
            }
            val scale = remember(locale) { ratingScale(locale) }
            val spoken = listOfNotNull(stringResource(MR.strings.preview_rating_description, value, scale), votes)
                .joinToString(", ")
            Row(
                modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    MaterialSymbols.RoundedFilled.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                CountingText(
                    value = it.score.toLong(),
                    countUp = countUp,
                    delayMs = countDelay,
                    reducedMotion = fill.reducedMotion,
                    format = { score -> ratingFormat.format(score / 10.0) },
                    style = valueStyle,
                )
                count?.let { c ->
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(MR.strings.preview_rating_votes_short, c),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        stats.forEach { stat ->
            val text = remember(stat.count, locale) { compactCount(stat.count, locale) }
            val spoken =
                pluralStringResource(stat.spoken, stat.count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), text)
            Row(
                modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    stat.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                CountingText(
                    value = stat.count,
                    countUp = countUp,
                    delayMs = countDelay,
                    reducedMotion = fill.reducedMotion,
                    format = compactFormat::format,
                    style = valueStyle,
                )
            }
        }
    }
}

/** Mihon's library, interval, tracking and WebView actions as four tonal tiles, with its labels and long presses. */
@Composable
private fun SeriesActionTiles(
    manga: Manga,
    trackingCount: Int,
    nextUpdate: Instant?,
    onAddToLibraryClicked: () -> Unit,
    onEditCategory: (() -> Unit)?,
    onEditIntervalClicked: (() -> Unit)?,
    onTrackingClicked: () -> Unit,
    onWebViewClicked: (() -> Unit)?,
    onWebViewLongClicked: (() -> Unit)?,
) {
    val nextUpdateDays = remember(nextUpdate) {
        nextUpdate?.let { Clock.System.now().daysUntil(it, TimeZone.currentSystemDefault()).coerceAtLeast(0) }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Every tile as tall as the tallest, when a label wraps
            .height(IntrinsicSize.Min)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val favorite = manga.favorite
        ActionTile(
            label = stringResource(if (favorite) MR.strings.in_library else MR.strings.add_to_library),
            icon = if (favorite) MaterialSymbols.RoundedFilled.Favorite else MaterialSymbols.Rounded.Favorite,
            active = favorite,
            onClick = onAddToLibraryClicked,
            onLongClick = onEditCategory,
        )
        ActionTile(
            label = when (nextUpdateDays) {
                null -> stringResource(MR.strings.not_applicable)
                0 -> stringResource(MR.strings.manga_interval_expected_update_soon)
                else -> pluralStringResource(MR.plurals.day, count = nextUpdateDays, nextUpdateDays)
            },
            icon = MaterialSymbols.Rounded.HourglassEmpty,
            active = manga.fetchInterval < 0,
            onClick = { onEditIntervalClicked?.invoke() },
        )
        ActionTile(
            label = if (trackingCount == 0) {
                stringResource(MR.strings.manga_tracking_tab)
            } else {
                pluralStringResource(MR.plurals.num_trackers, count = trackingCount, trackingCount)
            },
            icon = if (trackingCount == 0) MaterialSymbols.Rounded.Sync else MaterialSymbols.Rounded.Check,
            active = trackingCount > 0,
            onClick = onTrackingClicked,
        )
        if (onWebViewClicked != null) {
            ActionTile(
                label = stringResource(MR.strings.action_web_view),
                icon = MaterialSymbols.Rounded.Public,
                active = false,
                onClick = onWebViewClicked,
                onLongClick = onWebViewLongClicked,
            )
        }
    }
}

@Composable
private fun RowScope.ActionTile(
    label: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(colors.surfaceContainer)
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) colors.primary else colors.onSurface,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) colors.primary else colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun hasDescription(manga: Manga): Boolean = !manga.description.isNullOrBlank() || manga.notes.isNotBlank()

/** The description with its skeleton; it uncovers top down as it comes in, and crossfades when it changes. */
@Composable
private fun DescriptionSlot(fill: SeriesFill, manga: Manga, defaultExpanded: Boolean, onEditNotes: () -> Unit) {
    val text = manga.description?.takeIf { it.isNotBlank() } to manga.notes
    val content: (@Composable (() -> Float) -> Unit)? = if (hasDescription(manga)) {
        { _ ->
            Crossfade(targetState = text, animationSpec = fill.crossfadeSpec(), label = "description") {
                SeriesDescription(manga.id, it.first, it.second, defaultExpanded, onEditNotes)
            }
        }
    } else {
        null
    }
    FillSlot(
        fill = fill,
        slot = SeriesFill.SLOT_DESCRIPTION,
        skeleton = { DescriptionSkeleton(fill, it) },
        motion = SlotMotion.Wipe,
        content = content,
    )
}

/** The genre line with its skeleton; the genres pop in one after another, and the line crossfades when it changes. */
@Composable
private fun GenresSlot(
    fill: SeriesFill,
    genres: List<String>,
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
    modifier: Modifier,
) {
    val content: (@Composable (() -> Float) -> Unit)? = if (genres.isNotEmpty()) {
        { elapsed ->
            Crossfade(targetState = genres, animationSpec = fill.crossfadeSpec(), label = "genres") { shown ->
                GenreLine(shown, onTagSearch, onCopyTag) { Modifier.chipPop(fill, it, elapsed) }
            }
        }
    } else {
        null
    }
    FillSlot(
        fill = fill,
        slot = SeriesFill.SLOT_GENRES,
        skeleton = { LineSkeleton(fill, it, GENRES_SKELETON_WIDTH) },
        modifier = modifier,
        motion = SlotMotion.Chips,
        alignment = Alignment.TopCenter,
        content = content,
    )
}

private val GENRES_SKELETON_WIDTH = 136.dp

/** Whether the About sheet holds more than the summary and tags, so the Details row is worth showing. */
private fun hasDetails(manga: Manga): Boolean = manga.rating != null || manga.hasStats ||
    manga.shownAltTitles.isNotEmpty() || manga.shownTrackers.isNotEmpty() || manga.shownLinks.isNotEmpty() ||
    manga.shownExtraInfo.isNotEmpty()

/** The row that opens the About sheet, worded from what the sheet holds beyond the summary and tags. */
@Composable
private fun SeriesDetailsRow(manga: Manga, onOpenAbout: () -> Unit) {
    val trackers = remember(manga.trackers) { manga.shownTrackers.size }
    val links = remember(manga.externalLinks) { manga.shownLinks.size }
    val label = buildList {
        add(stringResource(MR.strings.preview_details))
        if (trackers > 0) add(pluralStringResource(MR.plurals.preview_trackers_count, trackers, trackers))
        if (links > 0) add(pluralStringResource(MR.plurals.preview_links_count, links, links))
    }.joinToString(" · ")
    TonalRow(
        onClick = onOpenAbout,
        leading = {
            Icon(
                MaterialSymbols.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        },
        label = label,
    )
}

/** The rounded tonal row the Details and related-titles rows share: [leading], [label], a chevron. */
@Composable
internal fun TonalRow(
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private val TABLET_COVER_WIDTH = 220.dp
private val AUTHOR_SKELETON_WIDTH = 184.dp
