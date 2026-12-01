package neiro.filters

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * The source filter sheet's filters and the saved filters they are based on, and the only way to get new filters
 * from the source.
 *
 * @param loadDispatcher where the source builds its lists.
 */
@Stable
class FilterSheetState(
    private val loadDispatcher: CoroutineDispatcher,
    private val getFilterList: suspend () -> FilterList,
) {
    /**
     * The filters the sheet shows, null until a list is loaded.
     */
    var tree by mutableStateOf<FilterTree?>(null)
        private set

    /**
     * Whether a load the user is waiting for is running.
     */
    var busy by mutableStateOf(false)
        private set

    /**
     * The saved filters loaded into the sheet, which saving updates, null when none are.
     */
    var selected by mutableStateOf<SavedSearch?>(null)
        private set

    private val mutex = Mutex()
    private var busyLoads = 0

    /**
     * A fresh list from the source, or null when the source failed to build one.
     *
     * @param showBusy whether the user waits for it, so the sheet shows it's busy.
     */
    suspend fun load(showBusy: Boolean = true): FilterTree? {
        if (showBusy) {
            busyLoads++
            busy = true
        }
        return try {
            // Cancelling a load doesn't stop the source building its list, so the next waits for it
            mutex.withLock { withContext(loadDispatcher) { FilterTree(getFilterList()) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to get the source's filters" }
            null
        } finally {
            if (showBusy) busy = --busyLoads > 0
        }
    }

    /**
     * A fresh list from the source with [default]'s filters on it, or left at the source's defaults when [default] is
     * null or any of its filters doesn't fit.
     *
     * @return the list and whether it holds [default]'s filters, or null when the source failed to build one.
     */
    suspend fun loadDefault(default: SavedSearch?, showBusy: Boolean = true): Pair<FilterTree, Boolean>? {
        val tree = load(showBusy) ?: return null
        return tree to (default != null && tree.restoreFully(default.filters))
    }

    /**
     * Shows [tree], compared with [applied], what the browse screen shows, and with the selected saved filters.
     */
    fun show(tree: FilterTree, applied: List<SavedFilter>) {
        tree.setApplied(applied)
        tree.setBase(selected?.filters.orEmpty())
        this.tree = tree
    }

    /**
     * Loads [savedSearch], or none when null, without changing the sheet's values.
     */
    fun select(savedSearch: SavedSearch?) {
        selected = savedSearch
        tree?.setBase(savedSearch?.filters.orEmpty())
    }

    /**
     * Follows the loaded saved filters through a change to the source's saved filters, which may have renamed, updated or
     * deleted them.
     */
    fun onSavedSearchesChanged(savedSearches: List<SavedSearch>) {
        val selected = selected ?: return
        select(savedSearches.find { it.id == selected.id })
    }

    /**
     * Whether the sheet, searching with [query], differs from the loaded saved filters, or from the source's defaults
     * without any.
     */
    fun isModified(query: String?): Boolean {
        val selected = selected
        return tree?.isModified == true || query.orNullIfBlank() != selected?.query.orNullIfBlank()
    }

    private fun String?.orNullIfBlank() = this?.takeIf { it.isNotBlank() }
}
