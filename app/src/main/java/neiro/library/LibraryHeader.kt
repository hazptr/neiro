package neiro.library

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.components.AppBar
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.Lock
import neiro.look.LookIcon
import neiro.look.PlaceWord
import neiro.look.PlaceWords
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.lookCoverShape
import neiro.look.lookIcon
import neiro.preview.appLocale
import neiro.preview.languageName
import neiro.ui.SearchField
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active

/**
 * How far the library's header has gone up with the list. It goes and comes as the list scrolls, whole when that comes
 * to rest, and at the list's top it is always there.
 */
@Stable
internal class HeaderScroll {
    /** Its height, under the clock. */
    var height by mutableIntStateOf(0)
    private var gone by mutableFloatStateOf(0f)

    /** It stays: the list is searched, or something in it picked. */
    var isFixed = false

    /** Its place, for a list whose top is [scrolled] pixels away. */
    fun offset(scrolled: Int): Float = -minOf(gone, scrolled.toFloat())

    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!isFixed) gone = (gone - consumed.y).coerceIn(0f, height.toFloat())
            return Offset.Zero
        }
    }

    suspend fun rest() = move(isFixed || gone < height / 2f)

    /** Out of the way of a series opened on a low screen. */
    suspend fun hide() = move(isShown = false)

    private suspend fun move(isShown: Boolean) {
        val to = if (isShown) 0f else height.toFloat()
        if (gone != to) animate(gone, to, animationSpec = tween(MOVE_MS)) { value, _ -> gone = value }
    }
}

/** Where the mark of one row of views is, by index: it glides to the one [picked], and goes along with a swipe. */
@Stable
internal class ViewMark(at: Int) {
    private var at by mutableFloatStateOf(at.toFloat())

    /** A swipe to the view [next] is [part] of the way there. */
    fun place(next: Int, part: Float): Float = if (next < 0) at else lerp(at, next.toFloat(), part)

    /** It is there already, from a swipe. */
    fun land(index: Int) {
        if (index >= 0) at = index.toFloat()
    }

    suspend fun glide(index: Int) =
        animate(at, index.toFloat(), animationSpec = tween(MOVE_MS, easing = FastOutSlowInEasing)) { value, _ ->
            at = value
        }
}

/**
 * The library's top: the search field with the filters, the views of [tree] as words and the subviews of the [shown]
 * one under them, and the filters that are on. While [selecting] Mihon's bar has the field's place; [count] is how many
 * series a view lists, null when that isn't to be shown.
 */
@Composable
internal fun LibraryHeader(
    tree: List<ViewNode>,
    shown: Category,
    listed: Int,
    count: (Category) -> Int?,
    pages: SwipePages,
    selecting: Boolean,
    modifier: Modifier = Modifier,
) {
    val node = tree.firstOrNull { node -> node.holds(shown.id) } ?: tree.firstOrNull()
    val switcher = ViewSwitcher(rememberViewLooks(), rememberViewMenu(), rememberViewUnlocker())
    Column(modifier) {
        if (selecting) Spacer(Modifier.height(SELECTING_GAP)) else LibrarySearch(listed)
        val hasSheet = tree.size > MANY
        if (!LocalViewsAtSide.current && tree.isNotEmpty()) {
            Box(contentAlignment = Alignment.CenterEnd) {
                ViewWords(
                    views = tree.map { it.view },
                    indexOf = { id -> tree.indexOfFirst { it.holds(id) } },
                    shown = shown,
                    name = { viewName(it) },
                    count = { count(it) ?: listed.takeIf { _ -> it.id == LibraryViews.ALL_ID && it.id == shown.id } },
                    place = ViewMenuPlace.Tile,
                    pages = pages,
                    switcher = switcher,
                    end = if (hasSheet) ALL_VIEWS else 0.dp,
                )
                if (hasSheet) AllViews()
            }
        }
        if (node != null && node.children.isNotEmpty()) {
            val views = listOf(node.view) + node.children
            ViewWords(
                views = views,
                indexOf = { id -> views.indexOfFirst { it.id == id } },
                shown = shown,
                name = { if (it === node.view) stringResource(MR.strings.all) else it.visualName },
                count = count,
                place = ViewMenuPlace.Pill,
                pages = pages,
                switcher = switcher,
            )
        }
        ActiveFiltersChip()
    }
}

internal fun ViewNode.holds(id: Long) = view.id == id || children.any { it.id == id }

internal class ViewSwitcher(val look: (Category) -> ViewLook, val menu: ViewMenuHost, val unlocker: ViewUnlocker)

/** One row of views. [indexOf] gives a view's place in it, below 0 for none. */
@Composable
private fun ViewWords(
    views: List<Category>,
    indexOf: (Long) -> Int,
    shown: Category,
    name: @Composable (Category) -> String,
    count: (Category) -> Int?,
    place: ViewMenuPlace,
    pages: SwipePages,
    switcher: ViewSwitcher,
    end: Dp = 0.dp,
) {
    val libraryViews = remember { LibraryViews.instance }
    val selected = indexOf(shown.id).coerceAtLeast(0)
    val isMinor = place == ViewMenuPlace.Pill
    // Another view's subviews don't glide in from this one's
    val mark = remember(if (isMinor) views.first().id else null) { ViewMark(selected) }
    pages.marks[place] = { view -> mark.land(indexOf(view)) }
    LaunchedEffect(mark, selected) { mark.glide(selected) }
    val words = views.map { view ->
        val label = name(view)
        val look = switcher.look(view)
        PlaceWord(
            label = label,
            count = count(view).takeUnless { look.locked },
            onLongClick = { switcher.unlocker.hold(view, label) { switcher.menu.open(view, place) } },
            marks = {
                ViewMarks(look)
                ViewMenu(switcher.menu, view, place)
            },
            onClick = { switcher.unlocker.open(view, label) { libraryViews.select(view.id) } },
        )
    }
    val density = LocalDensity.current
    PlaceWords(
        words = words,
        end = { with(density) { end.roundToPx() } },
        selected = selected,
        place = { mark.place(pages.incomingView?.let(indexOf) ?: -1, pages.part) },
        minor = isMinor,
    )
}

/** [look]'s lock and what the library update does with it, in the [color] of what they stand on where it has one. */
@Composable
internal fun ViewMarks(look: ViewLook, color: Color? = null) {
    val mark = Modifier.padding(start = 6.dp)
    if (look.locked) {
        Icon(
            MaterialSymbols.Rounded.Lock,
            contentDescription = stringResource(MR.strings.neiro_view_locked),
            modifier = mark.size(16.dp),
            tint = color ?: LocalContentColor.current.copy(alpha = 0.7f),
        )
    }
    OpenedMark(look, size = 18.dp, modifier = mark)
    UpdateMark(
        look = look,
        size = 18.dp,
        modifier = mark,
        background = Color.Transparent,
        tint = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The field that narrows the [listed] series in place, with the filters. */
@Composable
private fun LibrarySearch(listed: Int) {
    val actions = LibraryChrome.actions
    val query = actions?.query.orEmpty()
    // The library's own query follows a moment behind what is typed
    var text by remember { mutableStateOf(query) }
    var isFocused by remember { mutableStateOf(false) }
    LaunchedEffect(query, isFocused) { if (!isFocused) text = query }
    val shownText = if (isFocused) text else query
    SearchField(
        query = shownText,
        placeholder = "${stringResource(MR.strings.action_search)} ${grouped(listed)}",
        onQueryChange = {
            text = it
            actions?.onQueryChange?.invoke(it.ifEmpty { null })
        },
        menu = listOf(
            AppBar.Action(
                title = stringResource(MR.strings.action_filter),
                icon = lookIcon(
                    LookIcon.FILTER,
                    MaterialSymbols.Rounded.FilterList,
                    selected = actions?.hasFilters == true,
                ),
                iconTint = MaterialTheme.colorScheme.active.takeIf { actions?.hasFilters == true },
                onClick = { actions?.onFilter?.invoke() },
            ),
        ),
        focusRequester = remember { FocusRequester() },
        modifier = Modifier.onFocusChanged { isFocused = it.hasFocus },
    )
}

/** The filters that are on, as one chip: tap for the filter sheet, ✕ turns them all off. Nothing while none are. */
@Composable
private fun ActiveFiltersChip() {
    val context = LocalContext.current
    val filters = remember { context.metroGraph<LibraryControlsGraph>().libraryFilters }
    val active by remember { filters.active() }.collectAsStateWithLifecycle(emptyList())
    if (active.isEmpty()) return
    val summary = active.map { filter ->
        val name = when (val label = filter.label) {
            is FilterLabel.Res -> stringResource(label.res).let { name ->
                if (filter.excluded) name.replaceFirstChar { it.lowercase() } else name
            }
            is FilterLabel.Name -> label.name
            is FilterLabel.Language -> languageName(label.tag, appLocale())
        }
        if (filter.excluded) stringResource(MR.strings.neiro_library_filter_not, name) else name
    }.joinToString(" · ")
    Surface(
        onClick = { LibraryChrome.actions?.onFilter?.invoke() },
        modifier = Modifier.padding(horizontal = appLook.margin, vertical = 6.dp),
        shape = lookCoverShape(MaterialTheme.shapes.extraLarge),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(Modifier.height(36.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = summary,
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = filters::clear, modifier = Modifier.size(36.dp)) {
                Icon(
                    MaterialSymbols.Rounded.Close,
                    contentDescription = stringResource(MR.strings.action_reset),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** [view]'s name: All's, the default category's, or the category's own. */
@Composable
internal fun viewName(view: Category): String =
    if (view.id == LibraryViews.ALL_ID) stringResource(MR.strings.all) else view.visualName

/** What the search field is higher than the bar that has its place while selecting. */
private val SELECTING_GAP = 8.dp
private const val MOVE_MS = 240

/** More views than this are hard to find as words. */
private const val MANY = 8
