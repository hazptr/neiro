package neiro.library

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.library.components.LibraryToolbarTitle
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Shuffle
import neiro.home.HomePreferences
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active
import tachiyomi.presentation.core.util.collectAsState

/**
 * The library's top bar outside selection mode: Browse's full-width search field, with the filter and the overflow
 * menu inside it, raised over the library scrolling under it ([FloatingLibraryBars]). Draws it and returns true, or
 * returns false, drawing nothing, for the classic library.
 */
@Composable
fun librarySearchBar(
    title: LibraryToolbarTitle,
    hasFilters: Boolean,
    searchQuery: String?,
    onSearchQueryChange: (String?) -> Unit,
    onClickFilter: () -> Unit,
    onClickRefresh: () -> Unit,
    onClickGlobalUpdate: () -> Unit,
    onClickOpenRandomManga: () -> Unit,
): Boolean {
    val classic by remember { HomePreferences.instance.classicLibrary }.collectAsState()
    if (classic) return false
    val focusRequester = remember { FocusRequester() }
    val filterTint = if (hasFilters) MaterialTheme.colorScheme.active else LocalContentColor.current
    // The library scrolls under the field; a scrim under the status bar keeps its icons readable over covers
    val scrim = MaterialTheme.colorScheme.background
    val statusBars = WindowInsets.statusBars
    neiro.ui.SearchField(
        query = searchQuery.orEmpty(),
        placeholder = stringResource(MR.strings.neiro_library_search_hint, title.text),
        onQueryChange = { onSearchQueryChange(it.ifEmpty { null }) },
        menu = listOf(
            AppBar.Action(
                title = stringResource(MR.strings.action_filter),
                icon = MaterialSymbols.Rounded.FilterList,
                iconTint = filterTint,
                onClick = onClickFilter,
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.action_update_library),
                icon = MaterialSymbols.Rounded.Refresh,
                onClick = onClickGlobalUpdate,
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.action_update_category),
                icon = MaterialSymbols.Rounded.Refresh,
                onClick = onClickRefresh,
            ),
            AppBar.OverflowAction(
                title = stringResource(MR.strings.action_open_random_manga),
                icon = MaterialSymbols.Rounded.Shuffle,
                onClick = onClickOpenRandomManga,
            ),
        ),
        focusRequester = focusRequester,
        modifier = Modifier
            .drawBehind {
                val top = statusBars.getTop(this).toFloat()
                val height = top + 24.dp.toPx()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to scrim.copy(alpha = 0.92f),
                        top / height to scrim.copy(alpha = 0.85f),
                        1f to Color.Transparent,
                        endY = height,
                    ),
                    size = Size(size.width, height),
                )
            }
            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .tourTarget(TourTarget.LibrarySearch),
        shadowElevation = 3.dp,
    )
    return true
}
