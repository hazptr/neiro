package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import neiro.story.clockHeight
import neiro.story.underClock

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

/** Goes on the bar that has the search field's place while selecting: nothing under it moves, so the page doesn't know it. */
@Composable
fun overSearch(): Modifier = Modifier.underClock(clockHeight())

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

    /** Whether series are being selected in the library. */
    internal val isSelecting: Boolean get() = LibraryListed.current != null && actions == null

    internal fun register(actions: State<LibraryActions>) {
        registered.value = actions
    }

    internal fun unregister(actions: State<LibraryActions>) {
        if (registered.value === actions) registered.value = null
    }
}
