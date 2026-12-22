package neiro.category

/** A row of the categories list: [parent] is null for a top-level category. */
data class NestRow(val id: Long, val parent: Long?)

/** A row's part of its card: a parent and its children share one card. */
enum class Segment { Single, Top, Middle, Bottom }

/**
 * The categories list as a hierarchy: each top-level category followed directly by its children (its block), so the
 * order shown is the order stored.
 */
object CategoryTree {

    /** [ids] in their order with each child moved directly under its parent; a child of a missing parent is top-level. */
    fun arrange(ids: List<Long>, parents: Map<Long, Long>): List<NestRow> {
        val present = ids.toSet()
        val rows = ids.map { id -> NestRow(id, parents[id]?.takeIf { it in present && it !in parents }) }
        val children = rows.filter { it.parent != null }.groupBy { it.parent }
        return rows.filter { it.parent == null }.flatMap { listOf(it) + children[it.id].orEmpty() }
    }

    /**
     * The whole list for [shown], the rows a list without some categories (closed library views) was left with, from
     * [all], the whole list before, arranged: a top-level row missing from [shown] keeps its place among the top-level
     * rows, a missing child its parent and its place after the sibling it followed; the rows shown keep their new order.
     */
    fun withHidden(shown: List<NestRow>, all: List<NestRow>): List<NestRow> {
        val shownIds = shown.mapTo(HashSet()) { it.id }
        if (all.all { it.id in shownIds }) return shown
        val shownTops = shown.filter { it.parent == null }.iterator()
        val tops = all.filter { it.parent == null }.mapNotNull { row ->
            when {
                row.id !in shownIds -> row
                shownTops.hasNext() -> shownTops.next()
                else -> null
            }
        } + shownTops.asSequence().toList()
        val children = LinkedHashMap<Long?, MutableList<NestRow>>()
        shown.filter { it.parent != null }.forEach { children.getOrPut(it.parent) { mutableListOf() }.add(it) }
        all.filter { it.parent != null }.groupBy { it.parent }.forEach { (parent, before) ->
            val now = children.getOrPut(parent) { mutableListOf() }
            before.forEachIndexed { index, row ->
                if (row.id in shownIds) return@forEachIndexed
                val after = before.subList(0, index).lastOrNull { earlier -> now.any { it.id == earlier.id } }
                now.add(after?.let { earlier -> now.indexOfFirst { it.id == earlier.id } + 1 } ?: 0, row)
            }
        }
        return tops.flatMap { top -> listOf(top) + children.remove(top.id).orEmpty() } +
            children.values.flatten().map { NestRow(it.id, null) }
    }

    /**
     * Where the row dragged to [rows]' row [id] ends up. [rows] holds the rows as they are at the drop, each with its
     * parent from before the drag; a dragged parent's children were taken out for the drag and are [children]. [intent]
     * is the sideways gesture: 1 to nest, -1 to un-nest, 0 to take the level from where it landed (inside a block it
     * joins that block; at a block's end or under a top-level row a child stays a child of that row's block and a
     * top-level row stays top-level). A row in [parents] has children not in [rows] (closed views) and stays top-level
     * like one with [children]. Returns the whole list, children back under their parent, or null when the row can't
     * nest there.
     */
    fun drop(
        rows: List<NestRow>,
        children: List<NestRow>,
        id: Long,
        intent: Int,
        parents: Set<Long> = emptySet(),
    ): List<NestRow>? {
        val index = rows.indexOfFirst { it.id == id }
        if (index < 0) return null
        val row = rows[index]
        val above = rows.getOrNull(index - 1)
        val below = rows.getOrNull(index + 1)
        val owner = above?.let { it.parent ?: it.id }
        val insideBlock = below != null && below.parent != null
        val parent = children.isNotEmpty() || id in parents
        val nest = when {
            intent > 0 -> true
            intent < 0 || parent -> false
            insideBlock -> true
            above?.parent != null -> row.parent != null
            else -> row.parent != null && row.parent == above?.id
        }
        val rest = rows.toMutableList().apply { removeAt(index) }
        if (nest) {
            if (owner == null || parent) return null
            rest.add(index, NestRow(id, owner))
        } else {
            val at = if (insideBlock) blockEnd(rest, index, below.parent) else index
            rest.addAll(at, listOf(NestRow(id, null)) + children)
        }
        return rest
    }

    /**
     * [rows] with [id] nested under the top-level category above it, or null when it can't be: a child, or a parent
     * (with children in [rows] or, not in [rows], in [parents]).
     */
    fun nest(rows: List<NestRow>, id: Long, parents: Set<Long> = emptySet()): List<NestRow>? {
        val index = rows.indexOfFirst { it.id == id }
        val row = rows.getOrNull(index) ?: return null
        val above = rows.getOrNull(index - 1) ?: return null
        if (row.parent != null || id in parents || rows.any { it.parent == id }) return null
        return rows.toMutableList().apply { set(index, NestRow(id, above.parent ?: above.id)) }
    }

    /** [rows] with child [id] made top-level after its parent's block, or null when it isn't a child. */
    fun unnest(rows: List<NestRow>, id: Long): List<NestRow>? {
        val index = rows.indexOfFirst { it.id == id }
        val row = rows.getOrNull(index) ?: return null
        if (row.parent == null) return null
        val rest = rows.toMutableList().apply { removeAt(index) }
        rest.add(blockEnd(rest, index, row.parent), NestRow(id, null))
        return rest
    }

    /** Each row's part of its card: a top-level row with children starts a card its children continue. */
    fun segments(rows: List<NestRow>): List<Segment> = rows.mapIndexed { index, row ->
        val next = rows.getOrNull(index + 1)
        when {
            row.parent == null -> if (next?.parent == row.id) Segment.Top else Segment.Single
            next?.parent == row.parent -> Segment.Middle
            else -> Segment.Bottom
        }
    }

    /** The index after the last child of [parent] at or after [from]. */
    private fun blockEnd(rows: List<NestRow>, from: Int, parent: Long?): Int {
        var end = from
        while (end < rows.size && rows[end].parent == parent) end++
        return end
    }
}
