package neiro.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Star
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Where the phone header's parts sit, and how far the list has scrolled past them: drives the cover's move into the
 * top bar, the hand-over of the title, and the fading of the lines that pass under the bar. All positions are in root
 * pixels as they are with the list at the top, so they only change when the layout does, not on every scrolled frame.
 */
@Stable
class SeriesHeaderState internal constructor(
    private val listState: LazyListState,
    metaState: State<MangaMeta?>,
    relatedState: State<List<Manga>>,
    aboutState: MutableState<Boolean>,
    /** The header's loading and fill motion. */
    internal val fill: SeriesFill,
    /** The pull to refresh gesture's state, shared by the list's gesture and the indicator over the cover. */
    internal val pull: PullToRefreshState,
) {
    /** The series' stored facts, read once for the screen. */
    internal val meta: MangaMeta? by metaState

    /** The source's related titles; empty until there are some. */
    internal val related: List<Manga> by relatedState

    /** Whether the About sheet is open; survives rotation. */
    internal var aboutOpen by aboutState

    /** The cover's place in the header. */
    internal var cover by mutableStateOf(Rect.Zero)

    /** The thumbnail's place in the top bar. */
    internal var thumbnail by mutableStateOf(Rect.Zero)

    /** The big title's top and height. */
    internal var titleTop by mutableFloatStateOf(0f)
    internal var titleHeight by mutableFloatStateOf(1f)

    /** Height of the big title's first line. */
    internal var titleLine by mutableFloatStateOf(1f)

    /** Bottom of the numbers row, or of the last header line: where the bar's mini line takes over. */
    internal var linesBottom by mutableFloatStateOf(0f)

    /** Bottom edge of the hero (the backdrop), where the action tiles begin. */
    internal var heroBottom by mutableFloatStateOf(0f)

    /** Bottom edge of the top bar. */
    internal var barBottom by mutableFloatStateOf(0f)

    /** Where the pull indicator sits, in root pixels: the list's area below the top bar. */
    internal var pullArea by mutableStateOf(Rect.Zero)

    /** How far the header has scrolled, in px; effectively infinite once it is out of the list's window. */
    internal fun scrolled(): Float =
        if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE

    /**
     * 0 with the list at the top, 1 once the middle of the title's first line has reached the bar: the cover's way
     * into the bar. The first line, not the whole title, so a title of several lines never runs into the cover.
     */
    internal fun morph(): Float {
        // Past the header (also right after coming back to a scrolled screen, before the header was ever laid out)
        if (listState.firstVisibleItemIndex > 0) return 1f
        if (cover == Rect.Zero || thumbnail == Rect.Zero) return 0f
        val distance = (titleTop + titleLine / 2 - barBottom).coerceAtLeast(1f)
        return (scrolled() / distance).coerceIn(0f, 1f)
    }

    /** How far a line at [top] with [height] has gone under the bar, 0 to 1. */
    internal fun under(top: Float, height: Float): Float {
        val scrolled = scrolled()
        if (scrolled == Float.MAX_VALUE) return 1f
        return ((scrolled - (top - barBottom)) / height.coerceAtLeast(1f)).coerceIn(0f, 1f)
    }

    /**
     * The cover's place now: from its own place in the header straight to the thumbnail's as [morph] goes from 0 to
     * 1. It moves slower than the list, so it rides just above the title, and never passes the bar on its way.
     */
    internal fun coverNow(): Rect {
        val progress = morph()
        return when {
            progress >= 1f -> thumbnail
            cover == Rect.Zero -> Rect.Zero
            else -> lerp(cover, thumbnail, progress)
        }
    }

    /** The top bar's background: none over the header, full once the cover has arrived. Steps of 5%, so the bar
     *  recomposes about 20 times over the whole move rather than on every frame. */
    val barAlpha: Float by derivedStateOf { (morph() * 20).toInt() / 20f }

    /** Whether the cover has (nearly) reached the bar, where its thumbnail takes the cover's tap. */
    internal val coverInBar: Boolean by derivedStateOf { morph() > COVER_IN_BAR }
}

/**
 * The phone header's state for one series screen; also reads the series' facts and related titles, once, and follows
 * the header's fill.
 */
@Composable
fun rememberSeriesHeader(listState: LazyListState, state: MangaViewModel.State.Success): SeriesHeaderState {
    val meta = rememberMangaMeta(state.manga.id)
    val related = neiro.related.rememberSeriesRelated(state)
    val about = rememberSaveable { mutableStateOf(false) }
    val fill = rememberSeriesFill(state)
    val pull = rememberPullToRefreshState()
    return remember(listState, meta, related, about, fill, pull) {
        SeriesHeaderState(listState, meta, related, about, fill, pull)
    }
}

/** Records the root bounds of what it modifies as they are with the list at the top. */
internal fun Modifier.restBounds(state: SeriesHeaderState?, onBounds: (Rect) -> Unit): Modifier =
    if (state == null) {
        this
    } else {
        onGloballyPositioned { coordinates ->
            val scrolled = state.scrolled()
            // Unclipped: boundsInRoot would cut off the part already scrolled under the list's top
            if (scrolled != Float.MAX_VALUE) {
                val position = coordinates.positionInRoot()
                onBounds(Rect(Offset(position.x, position.y + scrolled), coordinates.size.toSize()))
            }
        }
    }

/** Fades a header line out as it passes under the top bar. */
@Composable
internal fun Modifier.fadeUnderBar(state: SeriesHeaderState?): Modifier {
    if (state == null) return this
    val bounds = remember { mutableStateOf(Rect.Zero) }
    return restBounds(state) { bounds.value = it }
        .graphicsLayer {
            // Alpha on each draw: an offscreen buffer per line would be redrawn on every scrolled frame
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val rest = bounds.value
            // Shown until its place is known, rather than hidden for the first frame
            alpha = if (rest == Rect.Zero) 1f else 1f - state.under(rest.top, rest.height)
        }
}

/**
 * The top bar's title for the phone header: room for the cover (drawn by [SeriesHeaderOverlay]), the title and a mini
 * line with the rating and the first two counts, fading in as the header's own pass under the bar.
 */
@Composable
fun SeriesBarTitle(state: SeriesHeaderState, manga: Manga, onCoverClick: () -> Unit) {
    val meta = state.meta
    val stats = remember(meta) { meta?.let(::statItems).orEmpty() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = THUMB_HEIGHT * COVER_RATIO, height = THUMB_HEIGHT)
                .onGloballyPositioned { state.thumbnail = it.boundsInRoot() }
                .then(
                    if (state.coverInBar) {
                        Modifier.clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(MR.strings.manga_cover),
                            onClick = onCoverClick,
                        )
                    } else {
                        Modifier
                    },
                ),
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = manga.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer {
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    val shown = state.under(state.titleTop, state.titleHeight)
                    alpha = shown
                    translationY = (1f - shown) * 6.dp.toPx()
                },
            )
            val rating = meta?.rating
            if (rating != null || stats.isNotEmpty()) {
                Row(
                    modifier = Modifier.graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = state.under(state.linesBottom - MINI_LINE_RANGE.toPx(), MINI_LINE_RANGE.toPx())
                    },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val locale = appLocale()
                    val style = MaterialTheme.typography.labelMedium
                    val color = MaterialTheme.colorScheme.onSurfaceVariant
                    rating?.let {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                MaterialSymbols.RoundedFilled.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(ratingValue(it.score, locale), style = style, color = color, maxLines = 1)
                        }
                    }
                    stats.take(2).forEach { stat ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(stat.icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(2.dp))
                            Text(
                                remember(stat.count, locale) { compactCount(stat.count, locale) },
                                style = style,
                                color = color,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Drawn over the phone screen from the top bar's slot: the cover, which moves and shrinks from the header into the
 * bar's thumbnail as the list scrolls (one element, positioned in the draw phase only), the pull to refresh indicator
 * above it, and the About sheet.
 * [selecting]: chapter selection replaces the bar's title, so the thumbnail steps aside.
 */
@Composable
fun SeriesHeaderOverlay(
    state: SeriesHeaderState,
    manga: Manga,
    source: Source,
    selecting: Boolean,
    onTagSearch: (String) -> Unit,
    onCopyTag: (String) -> Unit,
) {
    val density = LocalDensity.current
    val width = with(density) { HERO_COVER_WIDTH.roundToPx() }
    val height = with(density) { (HERO_COVER_WIDTH / COVER_RATIO).roundToPx() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val shape = remember { RoundedCornerShape(HERO_COVER_CORNER) }
    Box(
        Modifier
            .onGloballyPositioned { origin = it.positionInRoot() }
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(width, height))
                // No size of its own, so the top bar's height and touch area stay Mihon's
                layout(0, 0) { placeable.place(0, 0) }
            },
    ) {
        SeriesCover(
            manga = manga,
            modifier = Modifier
                .size(HERO_COVER_WIDTH, HERO_COVER_WIDTH / COVER_RATIO)
                .graphicsLayer {
                    val now = state.coverNow()
                    if (now == Rect.Zero || now.width <= 0f) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val progress = state.morph()
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = now.left - origin.x
                    translationY = now.top - origin.y
                    scaleX = now.width / size.width
                    scaleY = now.height / size.height
                    this.shape = shape
                    clip = true
                    shadowElevation = lerp(HERO_COVER_ELEVATION.toPx(), 0f, progress)
                    alpha = if (selecting) 1f - progress else 1f
                },
            shape = shape,
        )
    }
    if (state.aboutOpen) {
        SeriesAboutSheet(
            manga = manga,
            meta = state.meta,
            source = source,
            onTagSearch = onTagSearch,
            onCopyTag = onCopyTag,
            onDismissRequest = { state.aboutOpen = false },
        )
    }
    SeriesPullIndicator(state)
    SeriesRefreshLine(state)
    neiro.related.RelatedTitlesSheetHost(manga, source)
}

internal const val COVER_RATIO = 2f / 3f
internal val HERO_COVER_WIDTH = 132.dp
internal val HERO_COVER_CORNER = 10.dp
private val HERO_COVER_ELEVATION = 8.dp
private val THUMB_HEIGHT = 40.dp
private const val COVER_IN_BAR = 0.9f

/** How much of the header's last line has to pass under the bar before the bar's mini line is fully shown. */
private val MINI_LINE_RANGE = 24.dp
