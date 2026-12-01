package neiro.filters

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Each source's saved filters and where its Popular and Latest go among them.
 *
 * They live in the app's preference store, one JSON value per source under [KEY_PREFIX], so the app settings part of
 * a backup carries them and a restore brings back each source's set as it was. The record of each entry has what a
 * database table would hold (id, source, name, query, filters, sort order, hidden, default), so it can move into one.
 */
@Inject
@SingleIn(AppScope::class)
class SavedFiltersStore(private val preferenceStore: PreferenceStore) {

    private val writeMutex = Mutex()

    // The last id given out; ids are never given out twice, see [nextId]
    private val lastId = preferenceStore.getLong(LAST_ID_KEY, 0)

    private fun preference(sourceId: Long): Preference<String> = preferenceStore.getString(KEY_PREFIX + sourceId, "")

    /**
     * The source's saved filters in their order, without those whose filters can't be read.
     */
    fun subscribe(sourceId: Long): Flow<List<SavedSearch>> {
        return preference(sourceId).changes()
            .map { StoredSource.read(it).searches(sourceId) }
            .distinctUntilChanged()
    }

    /**
     * Where the source's Popular and Latest go among its saved filters.
     */
    fun subscribeListingOrder(sourceId: Long): Flow<ListingOrder> {
        return preference(sourceId).changes()
            .map { StoredSource.read(it).listingOrder() }
            .distinctUntilChanged()
    }

    /**
     * The source's default saved filters, null when it has none or they can't be read.
     */
    fun getDefault(sourceId: Long): SavedSearch? {
        return StoredSource.read(preference(sourceId).get()).searches(sourceId).find { it.isDefault }
    }

    /**
     * The default saved filters of every source that has one, by source id.
     */
    fun getDefaults(): Map<Long, SavedSearch> {
        return preferenceStore.getAll().mapNotNull { (key, value) ->
            val sourceId = key.removePrefix(KEY_PREFIX).takeIf { key.startsWith(KEY_PREFIX) }?.toLongOrNull()
                ?: return@mapNotNull null
            val default = StoredSource.read(value as? String ?: return@mapNotNull null)
                .searches(sourceId)
                .find { it.isDefault }
                ?: return@mapNotNull null
            sourceId to default
        }
            .toMap()
    }

    /**
     * Saves the filters after the source's others, and after its Popular and Latest.
     *
     * @return their id, or null without saving when the source has saved filters whose name differs at most in the
     * case of ASCII letters.
     */
    suspend fun insert(sourceId: Long, name: String, query: String?, filters: List<SavedFilter>): Long? {
        return edit(sourceId) { source ->
            if (source.hasName(name)) return@edit source to null
            val id = nextId(source)
            source.copy(
                entries =
                source.entries + StoredEntry(id, name, query, SavedFilters.encode(filters), source.nextSortOrder()),
            ) to
                id
        }
    }

    /**
     * Gives the saved filters [id] the name, query and filters.
     *
     * @return false without saving when other saved filters of the source have the name, compared as in [insert].
     */
    suspend fun update(sourceId: Long, id: Long, name: String, query: String?, filters: List<SavedFilter>): Boolean {
        return edit(sourceId) { source ->
            if (source.hasName(name, except = id)) return@edit source to false
            source.map(id) { it.copy(name = name, query = query, filters = SavedFilters.encode(filters)) } to true
        }
    }

    /**
     * @return false without renaming when other saved filters of the source have the name, compared as in [insert].
     */
    suspend fun rename(sourceId: Long, id: Long, name: String): Boolean {
        return edit(sourceId) { source ->
            if (source.hasName(name, except = id)) return@edit source to false
            source.map(id) { it.copy(name = name) } to true
        }
    }

    /**
     * Makes the saved filters [id] the source's default, or leaves the source without one when [id] is null.
     */
    suspend fun setDefault(sourceId: Long, id: Long?) {
        edit(sourceId) { source ->
            source.copy(entries = source.entries.map { it.copy(isDefault = it.id == id) }) to Unit
        }
    }

    suspend fun setHidden(sourceId: Long, id: Long, hidden: Boolean) {
        edit(sourceId) { source -> source.map(id) { it.copy(hidden = hidden) } to Unit }
    }

    /**
     * Gives the source's saved filters the sort orders in [sortOrders], by id, and puts Popular and Latest at
     * [listingOrder].
     */
    suspend fun reorder(sourceId: Long, sortOrders: Map<Long, Long>, listingOrder: ListingOrder) {
        edit(sourceId) { source ->
            source.copy(
                popular = listingOrder.popular,
                latest = listingOrder.latest,
                entries = source.entries.map { entry ->
                    sortOrders[entry.id]?.let { entry.copy(sortOrder = it) }
                        ?: entry
                },
            ) to Unit
        }
    }

    suspend fun delete(sourceId: Long, id: Long) {
        edit(sourceId) { source -> source.copy(entries = source.entries.filter { it.id != id }) to Unit }
    }

    /**
     * Puts back the deleted [savedSearch] with its id and place, as [undeleted] lets it come back.
     */
    suspend fun undelete(savedSearch: SavedSearch, alternativeName: (attempt: Int) -> String) {
        edit(savedSearch.sourceId) { source ->
            val restored = savedSearch.undeleted(
                takenNames = source.entries.map { it.name },
                hasDefault = source.entries.any { it.isDefault },
                alternativeName = alternativeName,
            )
            val entry = StoredEntry(
                id = restored.id,
                name = restored.name,
                query = restored.query,
                filters = SavedFilters.encode(restored.filters),
                sortOrder = restored.sortOrder,
                hidden = restored.hidden,
                isDefault = restored.isDefault,
            )
            source.copy(entries = source.entries.filter { it.id != restored.id } + entry) to Unit
        }
    }

    private suspend fun <T> edit(sourceId: Long, block: (StoredSource) -> Pair<StoredSource, T>): T {
        return writeMutex.withLock {
            val preference = preference(sourceId)
            // A value that can't be read fails the write rather than being replaced
            val (edited, result) = block(StoredSource.decode(preference.get()))
            if (edited.isEmpty()) preference.delete() else preference.set(edited.encode())
            result
        }
    }

    /**
     * An id never given out before, also above every id [source] has, which a restored backup may have brought.
     */
    private fun nextId(source: StoredSource): Long {
        val id = maxOf(lastId.get(), source.entries.maxOfOrNull { it.id } ?: 0) + 1
        lastId.set(id)
        return id
    }

    companion object {
        const val KEY_PREFIX = "neiro_saved_filters_"
        private const val LAST_ID_KEY = "neiro_saved_filters_last_id"

        /**
         * For code Mihon creates without injection, like the global search and migration.
         */
        val instance: SavedFiltersStore by lazy {
            Injekt.get<Application>().metroGraph<SavedFiltersGraph>().savedFiltersStore
        }
    }
}

@ContributesTo(AppScope::class)
interface SavedFiltersGraph {
    val savedFiltersStore: SavedFiltersStore
}

/**
 * One source's saved filters as stored. [popular] and [latest] are null until the user moves them.
 */
@Serializable
internal data class StoredSource(
    val version: Int = 1,
    val popular: Long? = null,
    val latest: Long? = null,
    val entries: List<StoredEntry> = emptyList(),
) {
    fun listingOrder(): ListingOrder {
        if (popular == null || latest == null) return ListingOrder.DEFAULT
        return ListingOrder(popular, latest)
    }

    /**
     * The saved filters in their order, then by name, without those whose filters this version can't read.
     */
    fun searches(sourceId: Long): List<SavedSearch> {
        return entries
            .sortedWith(compareBy<StoredEntry> { it.sortOrder }.thenBy { it.name })
            .mapNotNull { it.decodeOrNull(sourceId) }
    }

    fun hasName(name: String, except: Long? = null): Boolean {
        return entries.any { it.id != except && it.name.equalsIgnoreAsciiCase(name) }
    }

    /**
     * After every saved filter and after Popular and Latest.
     */
    fun nextSortOrder(): Long {
        val order = listingOrder()
        return maxOf(entries.maxOfOrNull { it.sortOrder } ?: -1, order.popular, order.latest) + 1
    }

    fun map(id: Long, transform: (StoredEntry) -> StoredEntry): StoredSource {
        return copy(entries = entries.map { if (it.id == id) transform(it) else it })
    }

    fun isEmpty() = entries.isEmpty() && popular == null && latest == null

    fun encode(): String = json.encodeToString(this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * @throws IllegalArgumentException if [string] isn't saved filters this version reads.
         */
        fun decode(string: String): StoredSource {
            if (string.isEmpty()) return StoredSource()
            return json.decodeFromString<StoredSource>(string)
        }

        /**
         * Like [decode], but none when [string] can't be read.
         */
        fun read(string: String): StoredSource {
            return try {
                decode(string)
            } catch (e: IllegalArgumentException) {
                logcat(LogPriority.ERROR, e) { "Saved filters can't be read" }
                StoredSource()
            }
        }
    }
}

/**
 * Saved filters as stored, their filters still encoded so entries this version can't read are kept as they are.
 */
@Serializable
internal data class StoredEntry(
    val id: Long,
    val name: String,
    val query: String? = null,
    val filters: String,
    val sortOrder: Long = 0,
    val hidden: Boolean = false,
    val isDefault: Boolean = false,
) {
    fun decodeOrNull(sourceId: Long): SavedSearch? {
        return try {
            SavedSearch(id, sourceId, name, query, SavedFilters.decode(filters), isDefault, hidden, sortOrder)
        } catch (e: IllegalArgumentException) {
            logcat(LogPriority.WARN, e) { "Skipping saved filters $id, their filters can't be read" }
            null
        }
    }
}
