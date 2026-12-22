package neiro.library

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.flow.drop
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.Search
import mihon.presentation.core.util.isTabletUi
import neiro.home.HomePreferences
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.Badge
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.abs

/**
 * The library's controls at the bottom: the round Continue reading button above a round Search button, which opens
 * into the search field across the whole width, a bar on the keyboard while it is up. With [bar] (the home screen's
 * floating tab bar) the button sits to the bar's right and the bar narrows for it. With the search field at the top
 * there is no Search button, and Continue reading sits to the bar's right instead, when [barFits] says the bar still
 * fits beside it. Null [actions] (another tab, selection mode) hide them and give the bar its width back. [buttonSize]
 * is the buttons' height and width, the bar's height next to them.
 */
@Composable
fun LibraryBottomControls(
    actions: LibraryActions?,
    buttonSize: Dp,
    modifier: Modifier = Modifier,
    barFits: (Dp) -> Boolean = { true },
    bar: (@Composable (Modifier) -> Unit)? = null,
) {
    val shown = actions != null
    // With the search field at the top there is no Search button here, only Continue reading
    val searchOnTop = searchOnTop()
    // The last actions, kept while the controls animate away
    val kept = remember { Kept<LibraryActions?>(null) }
    if (actions != null) kept.value = actions
    val searchOpen = actions?.query != null
    val fieldOpen = searchOpen && !searchOnTop
    val open by animateFloatAsState(if (fieldOpen) 1f else 0f, label = "searchOpen")
    val present by animateFloatAsState(if (shown && !searchOnTop) 1f else 0f, label = "controlsShown")
    // Kept on the keyboard until the field has closed, so it rides down with it
    val insets = if (fieldOpen || open > 0f) {
        WindowInsets.navigationBars.union(WindowInsets.ime)
    } else {
        WindowInsets.navigationBars
    }
    // How far the open field has become a bar on the keyboard, following the keyboard as it moves
    val dock = keyboardDock() * open
    // Read only while Continue reading can show: the Library tab, not selecting, not searching
    val next = continueReading(active = shown && !searchOpen)
    // Continue reading in the bar's row: with the field at the top, next to the floating tab bar
    val inRow = searchOnTop && bar != null
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 12.dp * (1f - dock), end = 12.dp * (1f - dock), top = 4.dp, bottom = 12.dp * (1f - dock)),
    ) {
        val full = maxWidth
        val row = rowContinue(next.takeIf { inRow && shown && !searchOpen }, full, buttonSize, barFits)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            if (shown && !inRow) {
                ContinueAbove(
                    next,
                    visible = !searchOpen,
                    size = buttonSize,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Box(Modifier.fillMaxWidth()) {
                if (bar != null && open < 1f) {
                    bar(
                        Modifier
                            .align(Alignment.CenterStart)
                            .width(full - (buttonSize + BUTTON_GAP) * present - row.space)
                            .graphicsLayer { alpha = 1f - open },
                    )
                }
                row.button(Modifier.align(Alignment.CenterEnd))
                val last = kept.value
                if (present > 0f && last != null) {
                    SearchMorph(
                        actions = last,
                        open = open,
                        dock = dock,
                        searchOpen = fieldOpen,
                        fullWidth = full,
                        size = buttonSize,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(lerp(buttonSize, full, open))
                            .height(buttonSize)
                            .graphicsLayer {
                                alpha = present
                                scaleX = HIDDEN_SCALE + (1f - HIDDEN_SCALE) * present
                                scaleY = scaleX
                            },
                    )
                }
            }
        }
    }
}

/**
 * The chapter to continue with while [active], null without one, with the Continue reading button turned off or while
 * not [active] (History isn't read then).
 */
@Composable
private fun continueReading(active: Boolean): ContinueReading? {
    val context = LocalContext.current
    val next = remember { context.metroGraph<LibraryControlsGraph>().libraryContinue.next }
    return if (active) next.collectAsStateWithLifecycle().value else null
}

/** Continue reading in the floating bar's row: the width it takes from the bar, and the button. */
@Stable
private class RowContinue(val space: Dp, val button: @Composable (Modifier) -> Unit)

/**
 * Continue reading for [item] next to a bar in [full] width, when [barFits] says the bar fits beside it (see
 * [LibraryBottomControls]); a null [item] hides it, taking no width once it has animated away.
 */
@Composable
private fun rowContinue(item: ContinueReading?, full: Dp, size: Dp, barFits: (Dp) -> Boolean): RowContinue {
    val kept = remember { Kept<ContinueReading?>(null) }
    item?.let { kept.value = it }
    val last = kept.value
    val fits = barFits(full - size - BUTTON_GAP)
    val visible by animateFloatAsState(if (item != null && fits) 1f else 0f, label = "continueShown")
    val space = (size + BUTTON_GAP) * visible
    return RowContinue(space) { modifier ->
        if (last != null && visible > 0f) {
            ContinueButton(
                item = last,
                size = size,
                modifier = modifier.graphicsLayer {
                    alpha = visible
                    scaleX = HIDDEN_SCALE + (1f - HIDDEN_SCALE) * visible
                    scaleY = scaleX
                },
            )
        }
    }
}

/**
 * Continue reading as a round button of [size]: the series' cover with the chapter's number as a badge; opens the
 * reader there.
 */
@Composable
internal fun ContinueButton(item: ContinueReading, size: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val label = continueLabel(item)
    Box(modifier.size(size)) {
        Surface(
            onClick = { context.startActivity(ReaderActivity.newIntent(context, item.mangaId, item.chapterId)) },
            modifier = Modifier
                .matchParentSize()
                .semantics { contentDescription = label },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 3.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = item.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(size - 16.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
            }
        }
        if (item.chapterNumber >= 0) {
            Badge(
                text = formatChapterNumber(item.chapterNumber),
                // Never wider than the button: a long number is cut, not spilled over its neighbours
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .widthIn(max = size)
                    .clearAndSetSemantics {},
                shape = CircleShape,
            )
        }
    }
}

/** Continue reading above the Search button, the same size and on the same centre line. */
@Composable
private fun ContinueAbove(next: ContinueReading?, visible: Boolean, size: Dp, modifier: Modifier) {
    // The last chapter, kept while the button animates away
    val kept = remember { Kept<ContinueReading?>(null) }
    next?.let { kept.value = it }
    AnimatedVisibility(
        visible = visible && next != null,
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = HIDDEN_SCALE),
        exit = fadeOut() + scaleOut(targetScale = HIDDEN_SCALE),
    ) {
        val item = kept.value ?: return@AnimatedVisibility
        ContinueButton(item, size)
    }
}

/** "Continue <title> chapter N", or with the chapter's name when it has no number. */
@Composable
private fun continueLabel(item: ContinueReading): String = if (item.chapterNumber >= 0) {
    stringResource(MR.strings.neiro_library_continue_numbered, item.title, formatChapterNumber(item.chapterNumber))
} else {
    stringResource(MR.strings.neiro_library_continue_named, item.title, item.chapterName)
}

/**
 * How far the keyboard is up, from 0 (down) to 1 (all the way), as it moves: the share of its travel, measured above
 * the navigation bar.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun keyboardDock(): Float {
    val density = LocalDensity.current
    return keyboardShare(
        ime = WindowInsets.ime.getBottom(density),
        navigation = WindowInsets.navigationBars.getBottom(density),
        source = WindowInsets.imeAnimationSource.getBottom(density),
        target = WindowInsets.imeAnimationTarget.getBottom(density),
    )
}

/**
 * The keyboard's [ime] inset as a share of its full height, the larger of the animation's [source] and [target] (both
 * the keyboard's height when it isn't moving), each less the [navigation] bar it covers.
 */
internal fun keyboardShare(ime: Int, navigation: Int, source: Int, target: Int): Float {
    val full = maxOf(source, target, ime) - navigation
    if (full <= 0) return 0f
    return ((ime - navigation).toFloat() / full).coerceIn(0f, 1f)
}

/**
 * The round Search button, and the search field it grows into ([open] from 0, the button, to 1, the field). With the
 * keyboard up the field becomes a square bar on it, its colour and a line on top ([dock] from 0, the pill, to 1).
 */
@Composable
private fun SearchMorph(
    actions: LibraryActions,
    open: Float,
    dock: Float,
    searchOpen: Boolean,
    fullWidth: Dp,
    size: Dp,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(size / 2 * (1f - dock)),
        color = lerp(colors.surfaceContainerHigh, colors.surfaceContainer, dock),
        shadowElevation = 3.dp,
    ) {
        Box {
            if (dock > 0f) {
                HorizontalDivider(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .graphicsLayer { alpha = dock },
                    color = colors.outlineVariant,
                )
            }
            if (open < 1f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(size)
                        .graphicsLayer { alpha = 1f - open }
                        .tourTarget(TourTarget.LibrarySearch)
                        .clickable(enabled = !searchOpen, role = Role.Button) {
                            SearchFocus.request()
                            actions.onQueryChange("")
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(MaterialSymbols.Rounded.Search, contentDescription = stringResource(MR.strings.action_search))
                    if (actions.hasFilters) {
                        // Filters on: a dot inside the button, clear of its edge
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = size / 4, end = size / 4)
                                .size(8.dp)
                                .background(MaterialTheme.colorScheme.active, CircleShape),
                        )
                    }
                }
            }
            if (searchOpen) {
                NoKeyboardPan()
                SearchRow(
                    actions = actions,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .wrapContentWidth(Alignment.End, unbounded = true)
                        .width(fullWidth)
                        .graphicsLayer { alpha = open },
                )
            }
        }
    }
}

/**
 * While shown, the keyboard doesn't pan the window to the focused field: the field follows the keyboard's insets alone,
 * else it rides up twice as far when the keyboard comes up under it.
 */
@Composable
private fun NoKeyboardPan() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val window = activity.window
        val previous = window.attributes.softInputMode
        window.setSoftInputMode(
            (previous and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        onDispose { window.setSoftInputMode(previous) }
    }
}

/** Whether the library's search field is at its top on this phone ([HomePreferences.librarySearchTop]). */
@Composable
internal fun searchOnTop(): Boolean {
    val top by remember { HomePreferences.instance.librarySearchTop }.collectAsState()
    return top && !isTabletUi()
}

/**
 * The search field at the top of the library: while search is closed, a field to tap (it opens search and takes the
 * keyboard) with the filter sheet and the library's ⋮, else the open field ([SearchRow]).
 */
@Composable
internal fun LibraryTopSearch(actions: LibraryActions, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .tourTarget(TourTarget.LibrarySearch),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
    ) {
        if (actions.query != null) {
            SearchRow(actions, Modifier)
            return@Surface
        }
        val view by LibraryViews.instance.selected.collectAsStateWithLifecycle()
        val colors = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .clickable(role = Role.Button) {
                    SearchFocus.request()
                    actions.onQueryChange("")
                }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(MaterialSymbols.Rounded.Search, contentDescription = null)
            }
            Text(
                text = stringResource(MR.strings.action_search),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Row {
                AppBarActions(
                    listOf(
                        AppBar.Action(
                            title = stringResource(MR.strings.action_filter),
                            icon = MaterialSymbols.Rounded.FilterList,
                            iconTint = colors.active.takeIf { actions.hasFilters },
                            onClick = actions.onFilter,
                        ),
                    ) + libraryMenu(actions, view),
                )
            }
        }
    }
}

/**
 * Whether the top search field shows: always while searching or while the view strip is in sight; once the strip has
 * scrolled away it leaves as the list scrolls down and comes back as it scrolls up, each once the list has moved
 * [turn] px that way, so a finger's jitter doesn't flip it.
 */
@Stable
internal class TopSearchScroll(private val turn: Float) {
    private var scrolledUp by mutableStateOf(true)

    /** How far the list has moved against [scrolledUp] since it last moved with it. */
    private var against = 0f

    /** The list moved by [dy] (negative: the content moves up, scrolling down). */
    fun scrolled(dy: Float) {
        if (dy == 0f) return
        if ((dy > 0f) == scrolledUp) {
            against = 0f
            return
        }
        against += abs(dy)
        if (against >= turn) {
            scrolledUp = dy > 0f
            against = 0f
        }
    }

    fun shown(searchOpen: Boolean, stripGone: Boolean): Boolean = searchOpen || !stripGone || scrolledUp

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            scrolled(available.y)
            return Offset.Zero
        }
    }
}

/** The open search field: back (closes it), the query, clear, the filter sheet and the library's ⋮. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchRow(actions: LibraryActions, modifier: Modifier) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val view by LibraryViews.instance.selected.collectAsStateWithLifecycle()
    // The keyboard comes up only when Search opened the field, not each time the library shows it again
    LaunchedEffect(Unit) { if (SearchFocus.take()) focusRequester.requestFocus() }
    // Back with the keyboard up closes only the keyboard; the field lets go of focus, the search stays
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeWasVisible && !imeVisible) focusManager.clearFocus()
        imeWasVisible = imeVisible
    }
    val field = rememberTextFieldState(actions.query.orEmpty())
    val onQueryChange by rememberUpdatedState(actions.onQueryChange)
    // The field's own queries in the order sent, which reach the library a little later and in that order
    val sent = remember { ArrayDeque<String>() }
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.drop(1).collect {
            sent.addLast(it)
            onQueryChange(it)
        }
    }
    // A query set from elsewhere (a series' tag) replaces the field's text
    LaunchedEffect(actions.query) {
        val query = actions.query ?: return@LaunchedEffect
        val index = sent.indexOf(query)
        if (index >= 0) {
            // One of the field's own: it and the ones before it have arrived
            repeat(index + 1) { sent.removeFirst() }
        } else if (query != field.text.toString()) {
            sent.clear()
            field.setTextAndPlaceCursorAtEnd(query)
        }
    }
    val query = field.text
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface)
    Row(
        modifier = modifier
            .fillMaxHeight()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = {
                focusManager.clearFocus()
                actions.onQueryChange(null)
            },
        ) {
            Icon(
                MaterialSymbols.AutoMirroredRounded.ArrowBack,
                contentDescription = stringResource(MR.strings.action_bar_up_description),
            )
        }
        BasicTextField(
            state = field,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = style,
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { focusManager.clearFocus() },
            decorator = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            stringResource(MR.strings.action_search),
                            style = style,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            IconButton(
                onClick = {
                    field.clearText()
                    focusRequester.requestFocus()
                },
            ) {
                Icon(MaterialSymbols.Rounded.Close, contentDescription = stringResource(MR.strings.action_reset))
            }
        }
        // Its own row, so the ⋮ menu opens at the ⋮, not at the field's start
        Row {
            AppBarActions(
                listOf(
                    AppBar.Action(
                        title = stringResource(MR.strings.action_filter),
                        icon = MaterialSymbols.Rounded.FilterList,
                        iconTint = colors.active.takeIf { actions.hasFilters },
                        onClick = actions.onFilter,
                    ),
                ) + libraryMenu(actions, view),
            )
        }
    }
}

/** Whether the search field takes focus when it shows next: set by the Search buttons, taken by the field. */
internal object SearchFocus {
    private var requested = false

    fun request() {
        requested = true
    }

    fun take(): Boolean = requested.also { requested = false }
}

/** A value kept across compositions without being state: the last one shown while something animates away. */
private class Kept<T>(var value: T)

private val BUTTON_GAP = 8.dp
private const val HIDDEN_SCALE = 0.8f
