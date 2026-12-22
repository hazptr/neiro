package neiro.library

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.DropdownMenuItem
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Shuffle
import neiro.home.HomePreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/**
 * The library's top bar outside selection mode, in Neiro's layout: nothing on screen (the view strip, the Search button
 * and the filter sheet take its place), it hands its search and actions to them ([LibraryChrome]). Returns true, or
 * false for the classic library, leaving Mihon's bar.
 */
@Composable
fun libraryChrome(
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
    val actions = rememberUpdatedState(
        LibraryActions(
            query = searchQuery,
            hasFilters = hasFilters,
            onQueryChange = onSearchQueryChange,
            onFilter = onClickFilter,
            onUpdateView = onClickRefresh,
            onUpdateLibrary = onClickGlobalUpdate,
            onRandom = onClickOpenRandomManga,
        ),
    )
    DisposableEffect(actions) {
        LibraryChrome.register(actions)
        onDispose { LibraryChrome.unregister(actions) }
    }
    return true
}

/** The library's search and actions, for its controls outside the top bar. A null [query] is search closed. */
@Immutable
data class LibraryActions(
    val query: String?,
    val hasFilters: Boolean,
    val onQueryChange: (String?) -> Unit,
    val onFilter: () -> Unit,
    val onUpdateView: () -> Unit,
    val onUpdateLibrary: () -> Unit,
    val onRandom: () -> Unit,
)

/** The library's actions while its screen is up outside selection mode, else null. */
object LibraryChrome {
    private val registered = mutableStateOf<State<LibraryActions>?>(null)

    val actions: LibraryActions? get() = registered.value?.value

    internal fun register(actions: State<LibraryActions>) {
        registered.value = actions
    }

    internal fun unregister(actions: State<LibraryActions>) {
        if (registered.value === actions) registered.value = null
    }
}

/** Whether the home screen draws the library's controls by its floating tab bar; the library draws them otherwise. */
val LocalLibraryControlsHosted = staticCompositionLocalOf { false }

/** Whether the home screen's rail shows the library's views, Search and Continue reading ([LibraryRail]). */
val LocalLibraryRail = staticCompositionLocalOf { false }

/** The library's overflow actions: Update library, Update category (not for All, which is the library), Open random. */
@Composable
internal fun libraryMenu(actions: LibraryActions, view: Long): List<AppBar.OverflowAction> = listOfNotNull(
    AppBar.OverflowAction(
        title = stringResource(MR.strings.action_update_library),
        icon = MaterialSymbols.Rounded.Refresh,
        onClick = actions.onUpdateLibrary,
    ),
    AppBar.OverflowAction(
        title = stringResource(MR.strings.action_update_category),
        icon = MaterialSymbols.Rounded.Refresh,
        onClick = actions.onUpdateView,
    ).takeIf { view != LibraryViews.ALL_ID },
    AppBar.OverflowAction(
        title = stringResource(MR.strings.action_open_random_manga),
        icon = MaterialSymbols.Rounded.Shuffle,
        onClick = actions.onRandom,
    ),
)

/**
 * The library sheet's ⋮ menu in Neiro's layout ([libraryMenu]); each item closes the sheet ([onDismissRequest]) first.
 * Null for the classic library, or while the library's actions aren't up.
 */
@Composable
fun librarySheetMenu(onDismissRequest: () -> Unit): (@Composable ColumnScope.(() -> Unit) -> Unit)? {
    val classic by remember { HomePreferences.instance.classicLibrary }.collectAsState()
    val actions = LibraryChrome.actions
    if (classic || actions == null) return null
    val view by LibraryViews.instance.selected.collectAsStateWithLifecycle()
    val menu = libraryMenu(actions, view)
    return { closeMenu ->
        menu.forEach { item ->
            DropdownMenuItem(
                text = { Text(item.title) },
                icon = item.icon,
                onClick = {
                    closeMenu()
                    onDismissRequest()
                    item.onClick()
                },
            )
        }
    }
}
