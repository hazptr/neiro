package neiro.filters

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FilterRowsTest {

    private val tree = FilterTree(sourceFilters())

    private fun keys(
        query: String? = null,
        expanded: Set<String> = emptySet(),
        changed: Set<String>? = null,
        tree: FilterTree = this.tree,
    ): List<String> {
        return filterRows(tree.nodes, query?.let { FilterQuery.of(it)!! }, changed) { id, opened ->
            opened || id in expanded
        }
            .map { it.key }
    }

    @Test
    fun `collapsed groups and sorts show only their heading`() {
        keys() shouldContainExactly listOf("0", "1", "2", "3", "4", "5", "6")
    }

    @Test
    fun `expanded groups and sorts show their rows after the heading`() {
        keys(expanded = setOf("1", "5")) shouldContainExactly
            listOf("0", "1", "1/0", "1/1", "1/2", "2", "3", "4", "5", "5/0", "5/1", "5/2", "6")
    }

    @Test
    fun `nested groups show their rows only when every group above is expanded`() {
        val nested = FilterTree(FilterList(Group("Outer", listOf(Group("Inner", listOf(CheckBox("Deep")))))))
        keys(expanded = setOf("0/0"), tree = nested) shouldContainExactly listOf("0")
        keys(expanded = setOf("0", "0/0"), tree = nested) shouldContainExactly listOf("0", "0/0", "0/0/0")
    }

    @Test
    fun `matching ignores case and Latin accents both ways`() {
        keys("COMEDIE") shouldContainExactly listOf("0", "1", "1/2")
        keys("  comédie ") shouldContainExactly listOf("0", "1", "1/2")
    }

    @Test
    fun `kana keep their voicing marks`() {
        val kana = FilterTree(FilterList(TriState("ガール"), TriState("カフェ")))
        keys("ガ", tree = kana) shouldContainExactly listOf("0")
        keys("カ", tree = kana) shouldContainExactly listOf("1")
    }

    @Test
    fun `a blank query is no query`() {
        FilterQuery.of("  ").shouldBeNull()
    }

    @Test
    fun `a group shown for what it holds is opened`() {
        val opened = mutableListOf<String>()
        filterRows(tree.nodes, FilterQuery.of("action"), null) { id, isOpened ->
            if (isOpened) opened += id
            isOpened
        }
        opened shouldContainExactly listOf("1")
    }

    @Test
    fun `a group whose name matches isn't opened and holds everything when expanded`() {
        keys("genre") shouldContainExactly listOf("0", "1")
        keys("genre", expanded = setOf("1")) shouldContainExactly listOf("0", "1", "1/0", "1/1", "1/2")
    }

    @Test
    fun `a select matching by an option is shown whole`() {
        val rows = filterRows(tree.nodes, FilterQuery.of("going"), null) { _, _ -> true }
        rows.map { it.key } shouldContainExactly listOf("4")
        rows.single() shouldBe FilterRow.Item(tree.nodes[4])
    }

    @Test
    fun `a sort matching by option shows only those options, one matching by name all of them`() {
        keys("popular") shouldContainExactly listOf("5", "5/1")
        keys("order") shouldContainExactly listOf("5")
        keys("order", expanded = setOf("5")) shouldContainExactly listOf("5", "5/0", "5/1", "5/2")
    }

    @Test
    fun `a header stays only above something shown before the next header or separator`() {
        val sections = FilterTree(
            FilterList(
                Filter.Header("Include"),
                CheckBox("Action"),
                CheckBox("Drama"),
                Filter.Separator(),
                Filter.Header("Exclude"),
                CheckBox("Action"),
                Filter.Header("Other"),
                CheckBox("Romance"),
                Filter.Separator(),
                CheckBox("Romance again"),
            ),
        )
        keys("action", tree = sections) shouldContainExactly listOf("0", "1", "4", "5")
        keys("romance", tree = sections) shouldContainExactly listOf("6", "7", "9")
    }

    @Test
    fun `nothing matching gives no rows`() {
        keys("xyz", expanded = setOf("1", "5")).shouldBeEmpty()
    }

    @Test
    fun `changed only keeps changed filters with what holds them, opened`() {
        val genres = tree.nodes[1] as GroupNode
        val changed = setOf(genres.children[1].id, tree.nodes[4].id, tree.nodes[5].id)

        keys(changed = changed) shouldContainExactly listOf("0", "1", "1/1", "4", "5", "5/0", "5/1", "5/2")
    }

    @Test
    fun `changed only and a query keep what passes both`() {
        val genres = tree.nodes[1] as GroupNode
        val changed = setOf(genres.children[1].id, genres.children[2].id, tree.nodes[6].id)

        keys("rom", changed = changed) shouldContainExactly listOf("0", "1", "1/1")
        keys("genres", changed = changed) shouldContainExactly listOf("0", "1", "1/1", "1/2")
        keys("action", changed = changed).shouldBeEmpty()
    }

    @Test
    fun `changed only with nothing changed gives no rows`() {
        keys(changed = emptySet()).shouldBeEmpty()
    }

    @Test
    fun `rows know the group or sort holding them`() {
        filterRows(tree.nodes, null, null) { _, _ -> true }
            .associate { it.key to it.parentId }
            .filterKeys { it in setOf("1", "1/0", "5/2") } shouldBe mapOf("1" to null, "1/0" to "1", "5/2" to "5")
    }

    @Test
    fun `headings tell how many rows they hold`() {
        filterRows(tree.nodes, null, null) { _, _ -> false }
            .filterIsInstance<FilterRow.Heading>()
            .map { it.size } shouldContainExactly listOf(3, 3)
    }
}
