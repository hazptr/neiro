package neiro.category

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CategoryTreeTest {

    private fun top(id: Long) = NestRow(id, null)
    private fun child(id: Long, parent: Long) = NestRow(id, parent)

    /** [rows] with [id] moved to [to] (an index in the list without it), as the vertical drag leaves them. */
    private fun moved(rows: List<NestRow>, id: Long, to: Int): List<NestRow> {
        val row = rows.first { it.id == id }
        return rows.filter { it.id != id }.toMutableList().apply { add(to, row) }
    }

    // 1 [2, 3] 4 5 [6]
    private val tree = listOf(top(1), child(2, 1), child(3, 1), top(4), top(5), child(6, 5))

    @Test
    fun `arrange puts each child under its parent in order`() {
        CategoryTree.arrange(listOf(3L, 4L, 1L, 2L, 5L), mapOf(2L to 4L, 3L to 1L, 5L to 9L)) shouldBe
            listOf(top(4), child(2, 4), top(1), child(3, 1), top(5))
        // A child of a child is top-level
        CategoryTree.arrange(listOf(1L, 2L, 3L), mapOf(2L to 1L, 3L to 2L)) shouldBe
            listOf(top(1), child(2, 1), top(3))
    }

    @Test
    fun `a parent moves with its block`() {
        // Parent 1 dragged (children out of the list) below 4
        val rows = moved(tree.filter { it.parent != 1L }, 1, 1)
        CategoryTree.drop(rows, listOf(child(2, 1), child(3, 1)), 1, 0) shouldBe
            listOf(top(4), top(1), child(2, 1), child(3, 1), top(5), child(6, 5))
    }

    @Test
    fun `a parent dropped inside a block goes after it and never nests`() {
        // 1's block dragged between 5 and 6
        val rows = moved(tree.filter { it.parent != 1L }, 1, 2)
        CategoryTree.drop(rows, listOf(child(2, 1), child(3, 1)), 1, 0) shouldBe
            listOf(top(4), top(5), child(6, 5), top(1), child(2, 1), child(3, 1))
        CategoryTree.drop(rows, listOf(child(2, 1), child(3, 1)), 1, 1) shouldBe null
    }

    @Test
    fun `a child reorders among its siblings`() {
        CategoryTree.drop(moved(tree, 3, 1), emptyList(), 3, 0) shouldBe
            listOf(top(1), child(3, 1), child(2, 1), top(4), top(5), child(6, 5))
        // Last child staying put, or dropped right under its parent alone
        CategoryTree.drop(tree, emptyList(), 3, 0) shouldBe tree
    }

    @Test
    fun `a child dropped elsewhere joins the block it lands in or becomes top-level`() {
        // Into 5's block, above 6
        CategoryTree.drop(moved(tree, 2, 4), emptyList(), 2, 0) shouldBe
            listOf(top(1), child(3, 1), top(4), top(5), child(2, 5), child(6, 5))
        // At the end of 5's block (the list's end): stays a child
        CategoryTree.drop(moved(tree, 2, 5), emptyList(), 2, 0) shouldBe
            listOf(top(1), child(3, 1), top(4), top(5), child(6, 5), child(2, 5))
        // Between 4 and 5: top-level
        CategoryTree.drop(moved(tree, 2, 3), emptyList(), 2, 0) shouldBe
            listOf(top(1), child(3, 1), top(4), top(2), top(5), child(6, 5))
        // To the top
        CategoryTree.drop(moved(tree, 2, 0), emptyList(), 2, 0) shouldBe
            listOf(top(2), top(1), child(3, 1), top(4), top(5), child(6, 5))
    }

    @Test
    fun `a top-level row dropped inside a block joins it`() {
        CategoryTree.drop(moved(tree, 4, 1), emptyList(), 4, 0) shouldBe
            listOf(top(1), child(4, 1), child(2, 1), child(3, 1), top(5), child(6, 5))
    }

    @Test
    fun `dragging right nests under the nearest top-level row above`() {
        CategoryTree.drop(tree, emptyList(), 4, 1) shouldBe
            listOf(top(1), child(2, 1), child(3, 1), child(4, 1), top(5), child(6, 5))
        // Moved under 5 and nested in one gesture
        CategoryTree.drop(moved(tree, 4, 5), emptyList(), 4, 1) shouldBe
            listOf(top(1), child(2, 1), child(3, 1), top(5), child(6, 5), child(4, 5))
        // A child moved out of its block stays nested when dragged right
        CategoryTree.drop(moved(tree, 2, 3), emptyList(), 2, 1) shouldBe
            listOf(top(1), child(3, 1), top(4), child(2, 4), top(5), child(6, 5))
    }

    @Test
    fun `the first row and a row with children can't nest`() {
        CategoryTree.drop(moved(tree, 4, 0), emptyList(), 4, 1) shouldBe null
        CategoryTree.drop(tree.filter { it.parent != 5L }, listOf(child(6, 5)), 5, 1) shouldBe null
    }

    @Test
    fun `dragging left un-nests after the block`() {
        CategoryTree.drop(tree, emptyList(), 2, -1) shouldBe
            listOf(top(1), child(3, 1), top(2), top(4), top(5), child(6, 5))
        CategoryTree.drop(tree, emptyList(), 3, -1) shouldBe
            listOf(top(1), child(2, 1), top(3), top(4), top(5), child(6, 5))
        // Left on a top-level row inside a block keeps it out of the block
        CategoryTree.drop(moved(tree, 4, 1), emptyList(), 4, -1) shouldBe
            listOf(top(1), child(2, 1), child(3, 1), top(4), top(5), child(6, 5))
    }

    @Test
    fun `accessibility nest and un-nest`() {
        CategoryTree.nest(tree, 4) shouldBe listOf(top(1), child(2, 1), child(3, 1), child(4, 1), top(5), child(6, 5))
        CategoryTree.nest(tree, 1) shouldBe null
        CategoryTree.nest(tree, 2) shouldBe null
        CategoryTree.nest(tree, 5) shouldBe null
        CategoryTree.unnest(tree, 2) shouldBe listOf(top(1), child(3, 1), top(2), top(4), top(5), child(6, 5))
        CategoryTree.unnest(tree, 4) shouldBe null
    }

    @Test
    fun `a parent and its children share a card`() {
        CategoryTree.segments(tree) shouldBe listOf(
            Segment.Top,
            Segment.Middle,
            Segment.Bottom,
            Segment.Single,
            Segment.Top,
            Segment.Bottom,
        )
    }

    @Test
    fun `rows left out of the list keep their place and nesting`() {
        // 4 is closed, and so is 3 (its own lock) under the open 1
        val shown = tree.filter { it.id != 4L && it.id != 3L }
        // Nothing moved: the same list back
        CategoryTree.withHidden(shown, tree) shouldBe tree
        // 5's block moved to the top: 4 keeps its place among the top-level rows, 3 its place after 2
        CategoryTree.withHidden(listOf(top(5), child(6, 5), top(1), child(2, 1)), tree) shouldBe
            listOf(top(5), child(6, 5), top(4), top(1), child(2, 1), child(3, 1))
        // 2 moved under 5: 3 is first under 1 now that the sibling it followed left
        CategoryTree.withHidden(listOf(top(1), top(5), child(6, 5), child(2, 5)), tree) shouldBe
            listOf(top(1), child(3, 1), top(4), top(5), child(6, 5), child(2, 5))
        // A closed first row stays first
        CategoryTree.withHidden(tree.drop(1).filter { it.parent != 1L }, tree) shouldBe tree
        CategoryTree.withHidden(tree, tree) shouldBe tree
    }

    @Test
    fun `a row whose children are all left out can't nest`() {
        // 6 is closed: 5 shows with no children but is still a parent
        val shown = tree.filter { it.id != 6L }
        val parents = setOf(1L, 5L)
        CategoryTree.nest(shown, 5, parents) shouldBe null
        CategoryTree.drop(shown, emptyList(), 5, 1, parents) shouldBe null
        // Dropped inside 1's block it goes after it, top-level
        CategoryTree.drop(moved(shown, 5, 1), emptyList(), 5, 0, parents) shouldBe
            listOf(top(1), child(2, 1), child(3, 1), top(5), top(4))
        CategoryTree.nest(shown, 4, parents) shouldBe
            listOf(top(1), child(2, 1), child(3, 1), child(4, 1), top(5))
    }
}
