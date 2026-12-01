package neiro.filters

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.ConcurrentHashMap

/**
 * Sets [filters], a fresh list from the source, to [default]'s filters only if each of them fits.
 *
 * @return whether [default] has filters and they were set, narrowing the search [filters] go into.
 */
fun applyDefaultFilters(filters: FilterList, default: SavedSearch?): Boolean {
    if (default == null || default.filters.isEmpty()) return false
    return SavedFilters.restoreFully(default.filters, SavedFilters.index(filters))
}

/**
 * Searches of many sources at once, like the global and migration searches, each with its source's default saved
 * filters when they fit its list.
 *
 * @param defaults the default saved filters by source id, read once for all the searches.
 */
class DefaultFilters(private val defaults: Map<Long, SavedSearch>) {

    private val applied = ConcurrentHashMap<Long, String>()

    /**
     * A fresh filter list of [source], set to its default saved filters when they fit.
     */
    fun filterList(source: Source): FilterList {
        val filters = source.getFilterList()
        val default = defaults[source.id]
        if (applyDefaultFilters(filters, default)) applied[source.id] = default!!.name else applied.remove(source.id)
        return filters
    }

    /**
     * The name of the default saved filters the last [filterList] of the source was set to, null when it wasn't.
     */
    fun appliedName(sourceId: Long): String? = applied[sourceId]

    companion object {
        /**
         * The default saved filters as they are now, or none when they can't be read.
         */
        fun load(): DefaultFilters {
            val defaults = try {
                SavedFiltersStore.instance.getDefaults()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to get the default saved filters" }
                emptyMap()
            }
            return DefaultFilters(defaults)
        }
    }
}
