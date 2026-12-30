package neiro.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.tachiyomi.ui.history.HistoryViewModel
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.CalendarMonth
import mihon.icons.materialsymbols.rounded.DeleteSweep
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.Search
import neiro.look.BarScroll
import neiro.look.LocalBarScroll
import neiro.look.LookIcon
import neiro.look.PlaceWord
import neiro.look.PlaceWords
import neiro.look.TabSeenEffect
import neiro.look.WORDS_HEIGHT
import neiro.look.WordKind
import neiro.look.appLook
import neiro.look.goesUp
import neiro.look.lookColors
import neiro.look.lookIcon
import neiro.look.lookMotion
import neiro.look.turns
import neiro.story.clockHeight
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active
import kotlin.math.roundToInt

/**
 * Home's words: Reading, New and History. They are drawn once, over the pages: on Reading they stand under Continue, or
 * over the row of a wide window, and stay at the top once that has scrolled away; on the way to the lists they rise there.
 */
@Stable
internal class HomeWords(
    /** Reading's. */
    val scroll: ScrollState,
) {
    /** Reading, which the [slot] is measured in. */
    var page: LayoutCoordinates? = null

    /** The room Reading leaves for them, in pixels of its page as if it weren't scrolled; null while it has none. */
    var slot by mutableStateOf<IntRect?>(null)

    /** A list's search or selection has their place. */
    var covered by mutableStateOf(false)

    /**
     * Where they go, [position] pages from Reading (0) towards the lists (1 and on); [top] is where they stop, with
     * the sides they take there.
     */
    fun at(position: Float, top: IntRect): IntRect {
        val slot = slot ?: return top
        val part = position.coerceIn(0f, 1f)
        val line = lerp(maxOf(slot.top - scroll.value, top.top), top.top, part)
        return IntRect(lerp(slot.left, top.left, part), line, lerp(slot.right, top.right, part), line)
    }
}

internal val LocalHomeWords = compositionLocalOf<HomeWords?> { null }

@Composable
internal fun rememberHomeWords(): HomeWords {
    val scroll = rememberScrollState()
    return remember(scroll) { HomeWords(scroll) }
}

/** The room for the words on Reading. */
@Composable
internal fun HomeWordsSlot(modifier: Modifier) {
    val words = LocalHomeWords.current ?: return
    DisposableEffect(words) { onDispose { words.slot = null } }
    Spacer(
        modifier.fillMaxWidth().height(WORDS_HEIGHT).onPlaced {
            val at = words.page?.localPositionOf(it) ?: return@onPlaced
            val left = at.x.roundToInt()
            val top = at.y.roundToInt() + words.scroll.value
            words.slot = IntRect(left, top, left + it.size.width, top + it.size.height)
        },
    )
}

/**
 * The words for [pages] over them. [position] is the page shown, with the part of the way to the next; below 0 and past
 * the last, the words leave with their page. The [mark] may still be on its way there. [newCount] is how many chapters
 * are new.
 */
@Composable
internal fun HomeWordsRow(
    words: HomeWords,
    pages: List<TopLevelRoute>,
    selected: Int,
    position: () -> Float,
    mark: () -> Float,
    /** How much of them is there. */
    seen: () -> Float,
    /** The camera's place at the sides of the pages. */
    cutout: WindowInsets,
    newCount: Int,
    /** Reading's bars, whose header they are. */
    reading: BarScroll,
    /** How far they have gone up from there, in pixels. */
    gone: () -> Float,
    onSelect: (TopLevelRoute) -> Unit,
) {
    val there = animateFloatAsState(if (words.covered) 0f else 1f, lookMotion.swap, label = "words")
    val isGone by remember(words) { derivedStateOf { words.covered && there.value == 0f } }
    if (isGone) return
    val colors = lookColors
    val density = LocalDensity.current
    val clock = WindowInsets.statusBars.getTop(density)
    val top = clock + with(density) { (HEADER - WORDS_HEIGHT).roundToPx() }
    DisposableEffect(reading, words, density, top) {
        reading.height = with(density) { HEADER.roundToPx() }
        reading.start = { (words.slot?.top ?: top) - top }
        onDispose { reading.height = 0 }
    }
    val sides = LocalLayoutDirection.current.let { cutout.getLeft(density, it) to cutout.getRight(density, it) }
    val actions = with(density) { ACTIONS.roundToPx() }
    val last = pages.lastIndex
    // The lists have their actions beside them
    val end = { (actions * position().coerceIn(0f, 1f)).roundToInt() }
    PlaceWords(
        words = pages.map { page ->
            val count = newCount.takeIf { page == TopLevelRoute.Updates && it > 0 }
            PlaceWord(
                label = when (page) {
                    HomeRoute -> stringResource(MR.strings.neiro_home_reading)
                    TopLevelRoute.Updates -> stringResource(MR.strings.neiro_home_word_new)
                    else -> stringResource(HomeTabs.title(page))
                },
                count = count,
                countDescription = count?.let {
                    pluralStringResource(MR.plurals.notification_chapters_generic, it, it)
                },
                onClick = { onSelect(page) },
            )
        },
        selected = selected.coerceIn(0, last),
        place = mark,
        end = end,
        modifier = Modifier
            // Before the page they're over
            .semantics {
                isTraversalGroup = true
                traversalIndex = -1f
            }
            .layout { measurable, constraints ->
                val at = position()
                val away = at - at.coerceIn(0f, last.toFloat())
                val place = words.at(at, IntRect(sides.first, top, constraints.maxWidth - sides.second, top))
                val placeable = measurable.measure(Constraints.fixedWidth(place.width))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val aside = (away * constraints.maxWidth).roundToInt() * if (layoutDirection.isRtl) -1 else 1
                    if (away > -1f && away < 1f) {
                        placeable.placeWithLayer(place.left - aside, place.top - gone().roundToInt()) {
                            alpha = seen() * there.value
                        }
                    }
                }
            }
            .drawWithContent {
                // The header that comes in their place, or goes, is under them and has a ground
                if (words.covered || there.value < 1f) {
                    drawContent()
                    return@drawWithContent
                }
                // What scrolls by goes under them, and at the top under the clock's side of them too
                val y = words.at(position(), IntRect(0, top, 0, top)).top
                val near = (1 - (y - top) / NEAR.toPx()).coerceIn(0f, 1f)
                val free = end() * near
                val width = size.width - free
                val left = if (layoutDirection.isRtl) free else 0f
                // The clock's side stays as they go
                val up = gone().roundToInt()
                val edge = (clock - y + up).toFloat()
                drawRect(colors.bg, Offset(left, edge - clock), Size(width, clock.toFloat()), alpha = near)
                val under = {
                    drawRect(colors.bg, Offset(left, 0f), Size(width, size.height))
                    drawRect(
                        colors.bg,
                        Offset(left, -(top - clock).toFloat()),
                        Size(width, (top - clock).toFloat()),
                        alpha = near,
                    )
                    drawContent()
                }
                if (up == 0) under() else clipRect(top = edge) { under() }
            },
    )
}

private val LayoutDirection.isRtl: Boolean get() = this == LayoutDirection.Rtl

/** Whether this is one of Home's pages, not a tab of its own. */
@Composable
internal fun onHome(): Boolean = LocalHomeWords.current != null

/** One of Home's lists, under the clock; its top bar is a [wordsHeader]. */
@Composable
internal fun HomeList(content: @Composable () -> Unit) {
    Box(Modifier.windowInsetsPadding(WindowInsets.statusBars).consumeWindowInsets(WindowInsets.statusBars)) {
        content()
    }
}

/** The actions of New beside the words, in place of Updates' title bar; false where that shows. */
@Composable
fun newHeader(selecting: Boolean, hasFilters: Boolean, onFilter: () -> Unit, onCalendar: () -> Unit): Boolean =
    wordsHeader(covered = selecting) {
        AppBarActions(
            listOf(
                AppBar.Action(
                    title = stringResource(MR.strings.action_filter),
                    icon = lookIcon(LookIcon.FILTER, MaterialSymbols.Rounded.FilterList),
                    iconTint = MaterialTheme.colorScheme.active.takeIf { hasFilters },
                    onClick = onFilter,
                ),
                AppBar.Action(
                    title = stringResource(MR.strings.action_view_upcoming),
                    icon = MaterialSymbols.Rounded.CalendarMonth,
                    onClick = onCalendar,
                ),
            ),
        )
    }

/** As [newHeader], History's. */
@Composable
fun historyHeader(
    selecting: Boolean,
    onSearch: (String?) -> Unit,
    onDialog: (HistoryViewModel.Dialog) -> Unit,
): Boolean =
    wordsHeader(covered = selecting) {
        AppBarActions(
            listOf(
                AppBar.Action(
                    title = stringResource(MR.strings.action_search),
                    icon = lookIcon(LookIcon.SEARCH, MaterialSymbols.Rounded.Search),
                    onClick = { onSearch("") },
                ),
                AppBar.Action(
                    title = stringResource(MR.strings.pref_clear_history),
                    icon = MaterialSymbols.Rounded.DeleteSweep,
                    onClick = { onDialog(HistoryViewModel.Dialog.DeleteAll) },
                ),
            ),
        )
    }

/** On the top bar of one of the lists: it goes with that, on Home and as a tab. */
@Composable
fun goesUp(): Modifier = Modifier.goesUp(LocalBarScroll.current, if (onHome()) 0.dp else clockHeight())

/** While this is there, a list's own bar has the place of the words. */
@Composable
internal fun CoversHomeWords() {
    val words = LocalHomeWords.current ?: return
    TabSeenEffect(words) {
        words.covered = true
        onDispose { words.covered = false }
    }
}

@Composable
private fun wordsHeader(covered: Boolean, actions: @Composable RowScope.() -> Unit): Boolean {
    if (!onHome()) return false
    if (covered) {
        CoversHomeWords()
        return false
    }
    // As high as the bar that comes in its place, so the list under it stays where it is
    Box(
        modifier = goesUp()
            .turns(false)
            .fillMaxWidth()
            .background(lookColors.bg)
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .height(HEADER),
        contentAlignment = Alignment.BottomEnd,
    ) {
        // Level with the words
        val up = appLook.wordStyle(WordKind.PLACES).foot / 2
        Row(Modifier.height(WORDS_HEIGHT).offset(y = -up).padding(end = 4.dp), content = actions)
    }
    return true
}

/** A top bar's height. */
internal val HEADER = 64.dp

/** Two buttons and the space after them. */
private val ACTIONS = 100.dp

/** From how far under their place at the top the words' ground begins to close over the page. */
private val NEAR = 24.dp
