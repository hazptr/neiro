package neiro.filters

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import kotlinx.serialization.json.Json
import java.util.IdentityHashMap
import kotlin.reflect.KClass

object SavedFilters {

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The values of [filters], read while the list is fresh from the source.
     */
    fun defaults(filters: FilterList): Defaults {
        return Defaults(filters.slots().associate { it.key to it.toSavedFilter() })
    }

    /**
     * Where each filter of [filters] sits, for [diff] to read its values from as they change. Good until the list is
     * replaced.
     */
    fun index(filters: FilterList): Index = Index(filters.slots())

    /**
     * The filters in [index] whose value differs from the same filter in [defaults]. A filter [defaults] doesn't have
     * is kept when it is set to anything but its type's empty value.
     */
    fun diff(index: Index, defaults: Defaults): List<SavedFilter> {
        return index.slots.mapNotNull { slot ->
            val value = slot.toSavedFilter() ?: return@mapNotNull null
            val default = defaults.values[slot.key]
            val keep = if (default != null || slot.key in defaults.values) value != default else !value.isEmpty()
            value.takeIf { keep }
        }
    }

    class Defaults internal constructor(internal val values: Map<Key, SavedFilter?>)

    class Index internal constructor(internal val slots: List<Slot>) {
        private val keys = slots.associateTo(IdentityHashMap<Filter<*>, Key>()) { it.filter to it.key }

        /**
         * The key saved filters find [filter] by, null for a filter without a value.
         */
        fun keyOf(filter: Filter<*>): Key? = keys[filter]
    }

    /**
     * What a saved filter is found by: its type, the names of the groups it is in and its own, and which of the filters
     * sharing those it is.
     */
    data class Key(val type: KClass<out SavedFilter>, val path: List<String>, val occurrence: Int)

    fun keyOf(saved: SavedFilter): Key = Key(saved::class, saved.path, saved.occurrence)

    /**
     * Whether [a] and [b] set the same filters to the same values, in any order and comparing selections by label
     * only, so a source moving its options doesn't tell them apart.
     */
    fun sameValues(a: List<SavedFilter>, b: List<SavedFilter>): Boolean {
        return a.mapTo(HashSet()) { it.withoutIndex() } == b.mapTo(HashSet()) { it.withoutIndex() }
    }

    /**
     * Sets the filters in [index], a fresh list from the source, to the values in [saved].
     *
     * @return how many of [saved] have no filter or option to go to.
     */
    fun restore(saved: List<SavedFilter>, index: Index): Int {
        val slots = index.slots.associateBy { it.key }
        return saved.count { savedFilter -> slots[keyOf(savedFilter)]?.setTo(savedFilter) != true }
    }

    /**
     * Sets the filters in [index], a fresh list from the source, to the values in [saved] only if each of them has a
     * filter and option to go to.
     *
     * @return whether the values were set.
     */
    fun restoreFully(saved: List<SavedFilter>, index: Index): Boolean {
        val slots = index.slots.associateBy { it.key }
        val targets = saved.map { savedFilter ->
            slots[keyOf(savedFilter)]?.takeIf { it.fits(savedFilter) } ?: return false
        }
        targets.forEachIndexed { i, slot -> slot.setTo(saved[i]) }
        return true
    }

    fun encode(saved: List<SavedFilter>): String {
        return json.encodeToString(saved)
    }

    /**
     * @throws IllegalArgumentException if [string] isn't a list of saved filters this app reads.
     */
    fun decode(string: String): List<SavedFilter> {
        return json.decodeFromString(string)
    }

    /**
     * @property labels the options of a select or sort, read once as an extension's options may build them each time.
     */
    internal class Slot(val filter: Filter<*>, val key: Key) {
        val labels: List<String>? = when (filter) {
            is Filter.Select<*> -> filter.values.map { it.toString() }
            is Filter.Sort -> filter.values.asList()
            else -> null
        }

        fun toSavedFilter(): SavedFilter? {
            val path = key.path
            val occurrence = key.occurrence
            return when (filter) {
                is Filter.CheckBox -> SavedFilter.CheckBox(path, occurrence, filter.state)
                is Filter.TriState -> SavedFilter.TriState(path, occurrence, filter.state)
                is Filter.Text -> SavedFilter.Text(path, occurrence, filter.state)
                is Filter.Select<*> -> labels!!.getOrNull(filter.state)
                    ?.let { SavedFilter.Select(path, occurrence, it, filter.state) }
                is Filter.Sort -> {
                    val selection = filter.state?.let { state ->
                        val label = labels!!.getOrNull(state.index) ?: return null
                        SavedFilter.Sort.Selection(label, state.index, state.ascending)
                    }
                    SavedFilter.Sort(path, occurrence, selection)
                }
                else -> null
            }
        }

        /**
         * Whether [setTo] can set the filter to [saved].
         */
        fun fits(saved: SavedFilter): Boolean = when (filter) {
            is Filter.CheckBox, is Filter.TriState, is Filter.Text -> true
            is Filter.Select<*> -> indexOfOption(labels!!, (saved as SavedFilter.Select).value, saved.index) != null
            is Filter.Sort -> (saved as SavedFilter.Sort).value
                ?.let { indexOfOption(labels!!, it.label, it.index) != null }
                ?: true
            else -> false
        }

        /**
         * @return false if the filter has no option matching [saved].
         */
        fun setTo(saved: SavedFilter): Boolean {
            when (val filter = filter) {
                is Filter.CheckBox -> filter.state = (saved as SavedFilter.CheckBox).value
                is Filter.TriState -> filter.state = (saved as SavedFilter.TriState).value
                is Filter.Text -> filter.state = (saved as SavedFilter.Text).value
                is Filter.Select<*> -> {
                    saved as SavedFilter.Select
                    filter.state = indexOfOption(labels!!, saved.value, saved.index) ?: return false
                }
                is Filter.Sort -> {
                    val selection = (saved as SavedFilter.Sort).value
                    filter.state = selection?.let {
                        val index = indexOfOption(labels!!, it.label, it.index) ?: return false
                        Filter.Sort.Selection(index, it.ascending)
                    }
                }
                else -> return false
            }
            return true
        }
    }

    private fun FilterList.slots(): List<Slot> {
        val occurrences = mutableMapOf<Pair<KClass<out SavedFilter>, List<String>>, Int>()
        return buildList {
            fun addSlots(filters: List<*>, groups: List<String>) {
                for (filter in filters) {
                    if (filter !is Filter<*>) continue
                    if (filter is Filter.Group<*>) {
                        addSlots(filter.state, groups + filter.name)
                        continue
                    }
                    val type = filter.savedType() ?: continue
                    val path = groups + filter.name
                    val occurrence = occurrences.getOrElse(type to path) { 0 }
                    occurrences[type to path] = occurrence + 1
                    add(Slot(filter, Key(type, path, occurrence)))
                }
            }
            addSlots(this@slots, emptyList())
        }
    }

    private fun Filter<*>.savedType(): KClass<out SavedFilter>? = when (this) {
        is Filter.CheckBox -> SavedFilter.CheckBox::class
        is Filter.TriState -> SavedFilter.TriState::class
        is Filter.Text -> SavedFilter.Text::class
        is Filter.Select<*> -> SavedFilter.Select::class
        is Filter.Sort -> SavedFilter.Sort::class
        else -> null
    }

    private fun SavedFilter.withoutIndex(): SavedFilter = when (this) {
        is SavedFilter.Select -> copy(index = 0)
        is SavedFilter.Sort -> copy(value = value?.copy(index = 0))
        else -> this
    }

    private fun SavedFilter.isEmpty(): Boolean = when (this) {
        is SavedFilter.CheckBox -> !value
        is SavedFilter.TriState -> value == Filter.TriState.STATE_IGNORE
        is SavedFilter.Text -> value.isEmpty()
        is SavedFilter.Select -> index == 0
        is SavedFilter.Sort -> value == null
    }

    /**
     * Where the option labelled [label] is among [labels]: by label when only one option has it, else [index] if that
     * option has it, else the first option that has it.
     */
    fun indexOfOption(labels: List<String>, label: String, index: Int): Int? {
        val matches = labels.indices.filter { labels[it] == label }
        return when {
            matches.isEmpty() -> null
            matches.size == 1 || index !in matches -> matches.first()
            else -> index
        }
    }
}
