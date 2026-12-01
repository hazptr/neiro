package neiro.filters

import androidx.compose.runtime.Immutable

/**
 * A row of the filter sheet's list.
 */
@Immutable
sealed interface FilterRow {
    val key: String

    /**
     * The id of the group or sort holding the row.
     */
    val parentId: String?

    /**
     * A filter shown as one row: a header, separator, check box, tri-state, text or select.
     */
    data class Item(val node: FilterNode) : FilterRow {
        override val key get() = node.id
        override val parentId get() = node.parentId
    }

    /**
     * The heading of a group or sort, followed by its rows when [expanded].
     *
     * @property size how many rows the group or sort holds.
     */
    data class Heading(val node: FilterNode, val expanded: Boolean, val size: Int) : FilterRow {
        override val key get() = node.id
        override val parentId get() = node.parentId
    }

    data class SortOption(val node: SortNode, val index: Int) : FilterRow {
        override val key get() = node.optionIds[index]
        override val parentId get() = node.id
    }
}

/**
 * Text to find in filter names, ignoring case and the accents of Latin letters.
 */
@Immutable
@ConsistentCopyVisibility
data class FilterQuery private constructor(private val text: String) {

    fun matches(searchName: String) = searchName.contains(text)

    companion object {
        /**
         * The query for [text], or null when it is blank.
         */
        fun of(text: CharSequence): FilterQuery? {
            return text.trim().takeIf { it.isNotEmpty() }?.let { FilterQuery(it.toString().normalizeForSearch()) }
        }
    }
}

/**
 * The rows for [nodes]. Reads only what the tree holds for good, never a value, so it may run off the main thread.
 *
 * With a [query], a filter is kept when its name matches or it is in a group or sort whose name does. A group or sort
 * kept for what it holds is opened and holds only that; one kept for its own name keeps everything, unopened. A select
 * is kept whole when its name or an option matches.
 *
 * With [changed], only the filters with those ids are kept, along with what holds them, opened. A changed sort keeps all its
 * options that the query keeps.
 *
 * While either applies, a header is kept only above something kept before the next header or separator, and
 * separators are left out.
 *
 * @param isExpanded whether the group or sort [id] is expanded, given whether it is [opened] for what it holds.
 */
fun filterRows(
    nodes: List<FilterNode>,
    query: FilterQuery?,
    changed: Set<String>?,
    isExpanded: (id: String, opened: Boolean) -> Boolean,
): List<FilterRow> {
    val rows = ArrayList<FilterRow>()
    FilterRowsBuilder(query, changed, isExpanded).add(rows, nodes, showAll = query == null)
    return rows
}

private class FilterRowsBuilder(
    private val query: FilterQuery?,
    private val changed: Set<String>?,
    private val isExpanded: (String, Boolean) -> Boolean,
) {
    private val filtering = query != null || changed != null

    fun add(rows: MutableList<FilterRow>, nodes: List<FilterNode>, showAll: Boolean) {
        var header: FilterRow? = null
        fun show(row: FilterRow) {
            header?.let(rows::add)
            header = null
            rows += row
        }

        for (node in nodes) {
            val nameMatches = showAll || query!!.matches(node.searchName)
            val isChanged = changed == null || node.id in changed
            when (node) {
                is HeaderNode -> if (filtering) header = FilterRow.Item(node) else rows += FilterRow.Item(node)
                is SeparatorNode -> if (filtering) header = null else rows += FilterRow.Item(node)
                is CheckBoxNode, is TriStateNode, is TextNode -> {
                    if (nameMatches && isChanged) show(FilterRow.Item(node))
                }
                is SelectNode -> {
                    if (isChanged && (nameMatches || node.searchOptions.any { query.matches(it) })) {
                        show(FilterRow.Item(node))
                    }
                }
                is SortNode -> {
                    if (!isChanged) continue
                    val options = if (nameMatches) {
                        node.options.indices.toList()
                    } else {
                        node.searchOptions.indices.filter { query.matches(node.searchOptions[it]) }
                    }
                    if (options.isEmpty()) continue
                    val expanded = isExpanded(node.id, !nameMatches || changed != null)
                    show(FilterRow.Heading(node, expanded, node.options.size))
                    if (expanded) options.mapTo(rows) { FilterRow.SortOption(node, it) }
                }
                is GroupNode -> {
                    if (nameMatches && changed == null) {
                        val expanded = isExpanded(node.id, false)
                        show(FilterRow.Heading(node, expanded, node.children.size))
                        if (expanded) add(rows, node.children, showAll = true)
                    } else {
                        val children = ArrayList<FilterRow>()
                        add(children, node.children, showAll = nameMatches)
                        if (children.isEmpty()) continue
                        val expanded = isExpanded(node.id, true)
                        show(FilterRow.Heading(node, expanded, node.children.size))
                        if (expanded) rows += children
                    }
                }
            }
        }
    }
}
