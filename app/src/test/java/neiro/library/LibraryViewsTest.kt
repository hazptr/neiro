package neiro.library

import androidx.work.workDataOf
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.domain.manga.model.Manga

class LibraryViewsTest {

    private val all = LibraryViews.all(LibrarySort.default)
    private fun category(id: Long) = Category(id = id, name = "c$id", order = id, flags = 0)
    private val default = category(0)
    private val a = category(1)
    private val a1 = category(2)
    private val a2 = category(3)
    private val b = category(4)

    // 1 [2, 3] 4
    private val parents = mapOf(2L to 1L, 3L to 1L)
    private val categories = ViewCategories(listOf(all, default, a, a1, a2, b), parents)

    // As Mihon groups them: a series in several categories is in each of their lists
    private val grouped = linkedMapOf(
        all to emptyList(),
        default to listOf(10L),
        a to listOf(11L, 12L),
        a1 to listOf(12L, 13L),
        a2 to listOf(14L),
        b to listOf(11L, 15L),
    )

    private val views = LibraryViews.compose(grouped, categories)

    @Test
    fun `All has every series once`() {
        views.getValue(all) shouldContainExactlyInAnyOrder listOf(10L, 11L, 12L, 13L, 14L, 15L)
    }

    @Test
    fun `a parent view has its own series and its children's once`() {
        views.getValue(a) shouldContainExactlyInAnyOrder listOf(11L, 12L, 13L, 14L)
    }

    @Test
    fun `a subview and a category without children keep their own`() {
        views.getValue(a1) shouldBe listOf(12L, 13L)
        views.getValue(a2) shouldBe listOf(14L)
        views.getValue(b) shouldBe listOf(11L, 15L)
        views.getValue(default) shouldBe listOf(10L)
    }

    @Test
    fun `views keep the categories' order, All first`() {
        views.keys.toList() shouldBe listOf(all, default, a, a1, a2, b)
    }

    @Test
    fun `empty views stay`() {
        val empty = linkedMapOf(all to emptyList(), a to emptyList(), a1 to emptyList<Long>())
        LibraryViews.compose(empty, ViewCategories(listOf(all, a, a1), parents)) shouldBe empty
    }

    @Test
    fun `the classic library's categories pass through`() {
        val classic = linkedMapOf(a to listOf(11L), a1 to listOf(12L))
        LibraryViews.compose(classic, listOf(a, a1)) shouldBe classic
    }

    @Test
    fun `a nesting naming a missing category is ignored`() {
        val stale = ViewCategories(listOf(all, a, b), mapOf(9L to 1L, 4L to 8L))
        val composed = LibraryViews.compose(linkedMapOf(all to emptyList(), a to listOf(11L), b to listOf(15L)), stale)
        composed.getValue(a) shouldBe listOf(11L)
        composed.getValue(b) shouldBe listOf(15L)
    }

    @Test
    fun `a deleted category's view falls back to All`() {
        val keys = views.keys
        LibraryViews.indexOf(keys, 3L) shouldBe 4
        LibraryViews.indexOf(keys, LibraryViews.ALL_ID) shouldBe 0
        LibraryViews.indexOf(keys, 99L) shouldBe 0
    }

    @Test
    fun `the switcher lists top-level views with their subviews`() {
        LibraryViews.tree(views.keys.toList(), parents) shouldBe listOf(
            ViewNode(all, emptyList()),
            ViewNode(default, emptyList()),
            ViewNode(a, listOf(a1, a2)),
            ViewNode(b, emptyList()),
        )
        // A child whose parent has no view is top-level
        LibraryViews.tree(listOf(all, a1), parents) shouldBe
            listOf(ViewNode(all, emptyList()), ViewNode(a1, emptyList()))
    }

    @Test
    fun `updating a parent covers its children`() {
        LibraryViewUpdate.updateIds(1L, parents) shouldBe setOf(1L, 2L, 3L)
        LibraryViewUpdate.updateIds(2L, parents) shouldBe null
        LibraryViewUpdate.updateIds(4L, parents) shouldBe null
    }

    @Test
    fun `All updates the whole library`() {
        LibraryViews.updateCategory(all) shouldBe null
        LibraryViews.updateCategory(a) shouldBe a
        LibraryViews.updateCategory(null) shouldBe null
    }

    @Test
    fun `an update job takes the ids it was given, else its one category`() {
        fun manga(vararg categories: Long) = LibraryManga(
            manga = Manga.create(),
            categories = categories.toList(),
            totalChapters = 0,
            readCount = 0,
            bookmarkCount = 0,
            latestUpload = null,
            chapterFetchedAt = null,
            lastRead = null,
        )
        val view = LibraryViewUpdate.inCategories(workDataOf(LibraryViewUpdate.KEY to longArrayOf(1L, 2L)), 1L)
        view(manga(2L)) shouldBe true
        view(manga(4L)) shouldBe false
        val one = LibraryViewUpdate.inCategories(workDataOf(LibraryViewUpdate.KEY to null), 1L)
        one(manga(1L, 4L)) shouldBe true
        one(manga(2L)) shouldBe false
    }

    @Test
    fun `views outside the library follow the stored categories`() {
        val renamed = b.copy(name = "renamed", order = 0)
        val added = category(9)
        // Reordered, renamed, one deleted (3), one added; the default category stays where it was
        LibraryViews.current(listOf(all, default, a, a1, a2, b), listOf(default, renamed, a, a1, added)) shouldBe
            listOf(all, default, renamed, a, a1, added)
        // Without series the default category isn't a view
        LibraryViews.current(listOf(all, a), listOf(default, a)) shouldBe listOf(all, a)
        // Classic library (no All): as published
        LibraryViews.current(listOf(a), listOf(default, a, b)) shouldBe listOf(a)
    }

    @Test
    fun `the library starts on the first view with a tile that isn't locked`() {
        val list = views.keys.toList()
        LibraryViews.home(list, parents, emptySet()) { false } shouldBe LibraryViews.ALL_ID
        LibraryViews.home(list, parents, setOf(LibraryViews.ALL_ID)) { false } shouldBe 0L
        LibraryViews.home(list, parents, setOf(LibraryViews.ALL_ID, 0L)) { false } shouldBe 1L
        LibraryViews.home(list, parents, setOf(LibraryViews.ALL_ID, 0L)) { it == 1L } shouldBe 4L
        LibraryViews.home(list, parents, setOf(LibraryViews.ALL_ID, 0L)) { true } shouldBe LibraryViews.ALL_ID
    }

    @Test
    fun `a view without a tile has one while shown, or when no other is left`() {
        val tree = LibraryViews.tree(views.keys.toList(), parents)
        val hidden = setOf(LibraryViews.ALL_ID, 0L)
        LibraryViews.tiles(tree, hidden, 1L).map { it.view.id } shouldBe listOf(1L, 4L)
        LibraryViews.tiles(tree, hidden, LibraryViews.ALL_ID).map { it.view.id } shouldBe
            listOf(LibraryViews.ALL_ID, 1L, 4L)
        val only = listOf(ViewNode(all, emptyList()))
        LibraryViews.tiles(only, hidden, LibraryViews.HOME_ID) shouldBe only
    }

    @Test
    fun `a swipe goes through views and subviews, past locked ones, and ends at the ends`() {
        val tree = LibraryViews.tree(views.keys.toList(), parents)
        LibraryViews.neighbour(tree, 1L, 1) { false } shouldBe 2L
        LibraryViews.neighbour(tree, 3L, 1) { false } shouldBe 4L
        LibraryViews.neighbour(tree, 4L, -1) { it == 3L } shouldBe 2L
        LibraryViews.neighbour(tree, 4L, 1) { false } shouldBe null
        LibraryViews.neighbour(tree, LibraryViews.ALL_ID, -1) { false } shouldBe null
    }
}
