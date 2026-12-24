package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The library's top bar outside selection mode: it draws nothing and hands its search and filters to
 * the [LibraryHeader], through [LibraryChrome]. Returns true, so Mihon's bar after the call stays unused.
 */
@Composable
fun libraryChrome(
    hasFilters: Boolean,
    searchQuery: String?,
    onSearchQueryChange: (String?) -> Unit,
    onClickFilter: () -> Unit,
): Boolean {
    val actions = rememberUpdatedState(
        LibraryActions(
            query = searchQuery,
            hasFilters = hasFilters,
            onQueryChange = onSearchQueryChange,
            onFilter = onClickFilter,
        ),
    )
    DisposableEffect(actions) {
        LibraryChrome.register(actions)
        onDispose { LibraryChrome.unregister(actions) }
    }
    return true
}

/** The library's search and filters, for its controls outside the top bar. A null [query] is search closed. */
@Immutable
data class LibraryActions(
    val query: String?,
    val hasFilters: Boolean,
    val onQueryChange: (String?) -> Unit,
    val onFilter: () -> Unit,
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

/** Whether the home screen's rail shows the library's views ([LibraryRail]). */
val LocalLibraryRail = staticCompositionLocalOf { false }
