package neiro.filters

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import java.text.Normalizer
import java.util.Locale

/**
 * The filters of one [FilterList] as the sheet shows them. The tree is built once per list and never changes; each
 * value lives in snapshot state and is written through to the source's [Filter].
 */
@Stable
class FilterTree(val filters: FilterList) {

    private val index = SavedFilters.index(filters)
    private val defaults = SavedFilters.defaults(filters)

    val nodes: List<FilterNode>

    private val valueNodes = ArrayList<ValueNode<*>>()

    /**
     * Changes whenever the filters or their options do, for state kept per layout.
     */
    val layout: Int

    init {
        var layout = 0
        fun build(filters: List<*>, parentId: String?): List<FilterNode> {
            return filters.mapIndexedNotNull { position, filter ->
                if (filter !is Filter<*>) return@mapIndexedNotNull null
                val id = if (parentId == null) "$position" else "$parentId/$position"
                val node = when (filter) {
                    is Filter.Header -> HeaderNode(id, parentId, filter.name)
                    is Filter.Separator -> SeparatorNode(id, parentId)
                    is Filter.Group<*> -> GroupNode(id, parentId, filter.name, build(filter.state, id))
                    is Filter.CheckBox -> CheckBoxNode(id, parentId, filter, index.keyOf(filter)!!)
                    is Filter.TriState -> TriStateNode(id, parentId, filter, index.keyOf(filter)!!)
                    is Filter.Text -> TextNode(id, parentId, filter, index.keyOf(filter)!!)
                    is Filter.Select<*> -> SelectNode(id, parentId, filter, index.keyOf(filter)!!)
                    is Filter.Sort -> SortNode(id, parentId, filter, index.keyOf(filter)!!)
                }
                layout = 31 * (31 * layout + id.hashCode()) + filter.name.hashCode()
                when (node) {
                    is SelectNode -> layout = 31 * layout + node.options.hashCode()
                    is SortNode -> layout = 31 * layout + node.options.hashCode()
                    else -> {}
                }
                if (node is ValueNode<*>) valueNodes += node
                node
            }
        }
        nodes = build(filters, null)
        this.layout = layout
    }

    // The baselines are plain fields set together; reading this makes a change to them observable
    private var baselines by mutableIntStateOf(0)

    /**
     * The filters that differ from the source's defaults.
     */
    val changed: List<ValueNode<*>> by derivedStateOf { valueNodes.filter { it.isChanged } }

    /**
     * Whether a filter differs from what the browse screen shows.
     */
    val isUnapplied: Boolean by derivedStateOf {
        baselines
        valueNodes.any { it.isUnapplied }
    }

    /**
     * Whether a filter differs from the saved filters loaded into the sheet.
     */
    val isModified: Boolean by derivedStateOf {
        baselines
        valueNodes.any { it.isModified }
    }

    /**
     * The values that differ from the source's defaults, as saved filters.
     */
    fun saved(): List<SavedFilter> = SavedFilters.diff(index, defaults)

    /**
     * Sets the filters to [saved]. Only for a tree whose values haven't been changed yet.
     *
     * @return how many of [saved] have no filter or option to go to.
     */
    fun restore(saved: List<SavedFilter>): Int {
        val unmatched = SavedFilters.restore(saved, index)
        readFilters()
        return unmatched
    }

    /**
     * Sets the filters to [saved] only if each of them has a filter and option to go to.
     */
    fun restoreFully(saved: List<SavedFilter>): Boolean {
        if (!SavedFilters.restoreFully(saved, index)) return false
        readFilters()
        return true
    }

    /**
     * Takes in values set on [filters] directly.
     */
    fun readFilters() {
        valueNodes.forEach { it.read() }
    }

    /**
     * Takes [saved] as what the browse screen shows, with every other filter at its default.
     */
    fun setApplied(saved: List<SavedFilter>) {
        val byKey = saved.associateBy(SavedFilters::keyOf)
        valueNodes.forEach { it.setApplied(byKey[it.key]) }
        baselines++
    }

    /**
     * Takes [saved] as the saved filters loaded into the sheet, with every other filter at its default.
     */
    fun setBase(saved: List<SavedFilter>) {
        val byKey = saved.associateBy(SavedFilters::keyOf)
        valueNodes.forEach { it.setBase(byKey[it.key]) }
        baselines++
    }
}

/**
 * A row of the filter sheet, or a group or sort of rows.
 *
 * @property id the index path of the filter, e.g. `3/12` for the 13th filter of the 4th one's group.
 * @property parentId the id of the group holding the filter.
 */
@Stable
sealed class FilterNode(val id: String, val parentId: String?, val name: String) {
    internal val searchName = name.normalizeForSearch()
}

class HeaderNode(id: String, parentId: String?, name: String) : FilterNode(id, parentId, name)

class SeparatorNode(id: String, parentId: String?) : FilterNode(id, parentId, "")

class GroupNode(id: String, parentId: String?, name: String, val children: List<FilterNode>) :
    FilterNode(id, parentId, name)

sealed class ValueNode<T>(
    id: String,
    parentId: String?,
    private val filter: Filter<T>,
    internal val key: SavedFilters.Key,
) : FilterNode(id, parentId, filter.name) {

    private val default = filter.state
    private var applied = default
    private var base = default
    private var state by mutableStateOf(default)

    val value: T get() = state

    internal val isChanged get() = state != default
    internal val isUnapplied get() = state != applied
    internal val isModified get() = state != base

    fun set(value: T) {
        filter.state = value
        state = value
    }

    internal fun read() {
        state = filter.state
    }

    internal fun setApplied(saved: SavedFilter?) {
        applied = baseline(saved)
    }

    internal fun setBase(saved: SavedFilter?) {
        base = baseline(saved)
    }

    private fun baseline(saved: SavedFilter?): T = if (saved == null) default else valueOf(saved, default)

    /**
     * The value [saved] sets this filter to, [otherwise] when it doesn't fit the filter.
     */
    protected abstract fun valueOf(saved: SavedFilter, otherwise: T): T
}

class CheckBoxNode internal constructor(
    id: String,
    parentId: String?,
    filter: Filter.CheckBox,
    key: SavedFilters.Key,
) : ValueNode<Boolean>(id, parentId, filter, key) {
    override fun valueOf(saved: SavedFilter, otherwise: Boolean) = (saved as? SavedFilter.CheckBox)?.value ?: otherwise
}

class TriStateNode internal constructor(
    id: String,
    parentId: String?,
    filter: Filter.TriState,
    key: SavedFilters.Key,
) : ValueNode<Int>(id, parentId, filter, key) {
    override fun valueOf(saved: SavedFilter, otherwise: Int) = (saved as? SavedFilter.TriState)?.value ?: otherwise
}

class TextNode internal constructor(
    id: String,
    parentId: String?,
    filter: Filter.Text,
    key: SavedFilters.Key,
) : ValueNode<String>(id, parentId, filter, key) {
    override fun valueOf(saved: SavedFilter, otherwise: String) = (saved as? SavedFilter.Text)?.value ?: otherwise
}

class SelectNode internal constructor(
    id: String,
    parentId: String?,
    filter: Filter.Select<*>,
    key: SavedFilters.Key,
) : ValueNode<Int>(id, parentId, filter, key) {
    val values: Array<*> = filter.values
    val options: List<String> = values.map { it.toString() }
    internal val searchOptions = options.map { it.normalizeForSearch() }

    override fun valueOf(saved: SavedFilter, otherwise: Int): Int {
        if (saved !is SavedFilter.Select) return otherwise
        return SavedFilters.indexOfOption(options, saved.value, saved.index) ?: otherwise
    }
}

class SortNode internal constructor(
    id: String,
    parentId: String?,
    filter: Filter.Sort,
    key: SavedFilters.Key,
) : ValueNode<Filter.Sort.Selection?>(id, parentId, filter, key) {
    val options: List<String> = filter.values.asList()
    internal val searchOptions = options.map { it.normalizeForSearch() }
    internal val optionIds = options.indices.map { "$id/$it" }

    override fun valueOf(saved: SavedFilter, otherwise: Filter.Sort.Selection?): Filter.Sort.Selection? {
        if (saved !is SavedFilter.Sort) return otherwise
        val selection = saved.value ?: return null
        val index = SavedFilters.indexOfOption(options, selection.label, selection.index) ?: return otherwise
        return Filter.Sort.Selection(index, selection.ascending)
    }
}

/**
 * Lower case without the accents of Latin letters. Marks on other scripts stay, as they tell letters apart there,
 * like the voicing marks of kana.
 */
internal fun String.normalizeForSearch(): String {
    val decomposed = Normalizer.normalize(this, Normalizer.Form.NFD)
    val stripped = StringBuilder(decomposed.length)
    var latinBase = false
    var i = 0
    while (i < decomposed.length) {
        val codePoint = decomposed.codePointAt(i)
        if (Character.getType(codePoint) == Character.NON_SPACING_MARK.toInt()) {
            if (!latinBase) stripped.appendCodePoint(codePoint)
        } else {
            latinBase = Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN
            stripped.appendCodePoint(codePoint)
        }
        i += Character.charCount(codePoint)
    }
    return Normalizer.normalize(stripped, Normalizer.Form.NFC).lowercase(Locale.ROOT)
}
