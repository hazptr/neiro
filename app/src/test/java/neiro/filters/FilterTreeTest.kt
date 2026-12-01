package neiro.filters

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class FilterTreeTest {

    @Test
    fun `nodes have index path ids and groups hold their children`() {
        val tree = FilterTree(sourceFilters())

        tree.nodes.map { it.id } shouldContainExactly listOf("0", "1", "2", "3", "4", "5", "6")
        val genres = tree.nodes[1] as GroupNode
        genres.children.map { it.id } shouldContainExactly listOf("1/0", "1/1", "1/2")
        (tree.nodes[5] as SortNode).optionIds shouldContainExactly listOf("5/0", "5/1", "5/2")
    }

    @Test
    fun `setting a value writes it through to the source's filter`() {
        val filters = sourceFilters()
        val tree = FilterTree(filters)

        tree.node<CheckBoxNode>("2").set(true)
        tree.node<TriStateNode>("1/1").set(Filter.TriState.STATE_EXCLUDE)

        (filters[2] as Filter.CheckBox).state shouldBe true
        ((filters[1] as Filter.Group<*>).state[1] as Filter.TriState).state shouldBe Filter.TriState.STATE_EXCLUDE
        tree.node<CheckBoxNode>("2").value shouldBe true
    }

    @Test
    fun `changed holds the filters that differ from the defaults`() {
        val tree = FilterTree(sourceFilters())
        val completed = tree.node<CheckBoxNode>("2")
        val action = tree.node<TriStateNode>("1/0")

        completed.set(true)
        action.set(Filter.TriState.STATE_INCLUDE)
        tree.changed shouldContainExactlyInAnyOrder listOf(completed, action)

        action.set(Filter.TriState.STATE_EXCLUDE)
        action.set(Filter.TriState.STATE_IGNORE)
        tree.changed shouldContainExactly listOf(completed)
    }

    @Test
    fun `a select or sort set back to its default isn't changed`() {
        val tree = FilterTree(sourceFilters())
        val status = tree.node<SelectNode>("4")
        val sort = tree.node<SortNode>("5")

        status.set(2)
        sort.set(Filter.Sort.Selection(1, ascending = true))
        tree.changed.size shouldBe 2

        status.set(0)
        sort.set(null)
        tree.changed.shouldBeEmpty()
    }

    @Test
    fun `picking another option sharing the default's label is a change`() {
        val tree = FilterTree(FilterList(Select("Year", arrayOf("Any", "2020", "2020"))))
        val year = tree.node<SelectNode>("0")

        year.set(2)
        tree.changed shouldContainExactly listOf(year)
        tree.saved() shouldBe listOf(SavedFilter.Select(listOf("Year"), value = "2020", index = 2))
    }

    @Test
    fun `unapplied tells whether a filter differs from what is shown`() {
        val tree = FilterTree(sourceFilters())
        val completed = tree.node<CheckBoxNode>("2")

        completed.set(true)
        tree.isUnapplied shouldBe true

        tree.setApplied(tree.saved())
        tree.isUnapplied shouldBe false
        tree.changed.size shouldBe 1

        completed.set(false)
        tree.isUnapplied shouldBe true
        completed.set(true)
        tree.isUnapplied shouldBe false
    }

    @Test
    fun `what is shown is found by name and option label, telling duplicates apart by index`() {
        val tree = FilterTree(FilterList(CheckBox("Completed"), Select("Year", arrayOf("Any", "2020", "2020"))))

        tree.setApplied(
            listOf(
                SavedFilter.CheckBox(listOf("Completed"), value = true),
                SavedFilter.Select(listOf("Year"), value = "2020", index = 2),
            ),
        )
        tree.isUnapplied shouldBe true

        tree.node<CheckBoxNode>("0").set(true)
        tree.node<SelectNode>("1").set(1)
        tree.isUnapplied shouldBe true
        tree.node<SelectNode>("1").set(2)
        tree.isUnapplied shouldBe false
    }

    @Test
    fun `modified tells whether a filter differs from the saved filters the sheet is based on`() {
        val tree = FilterTree(sourceFilters())
        tree.isModified shouldBe false

        tree.node<CheckBoxNode>("2").set(true)
        tree.isModified shouldBe true

        tree.setBase(listOf(SavedFilter.CheckBox(listOf("Completed"), value = true)))
        tree.isModified shouldBe false

        tree.node<SortNode>("5").set(Filter.Sort.Selection(0, ascending = true))
        tree.isModified shouldBe true
    }

    @Test
    fun `saved and restored values carry over to another list`() {
        val tree = FilterTree(sourceFilters())
        tree.node<TriStateNode>("1/2").set(Filter.TriState.STATE_INCLUDE)
        tree.node<SortNode>("5").set(Filter.Sort.Selection(2, ascending = true))

        val grown = FilterList(listOf(Filter.Header("New")) + sourceFilters())
        val other = FilterTree(grown)
        other.restore(tree.saved()) shouldBe 0

        other.node<TriStateNode>("2/2").value shouldBe Filter.TriState.STATE_INCLUDE
        other.node<SortNode>("6").value shouldBe Filter.Sort.Selection(2, ascending = true)
        other.changed.map { it.id } shouldContainExactlyInAnyOrder listOf("2/2", "6")
    }

    @Test
    fun `restoring fully changes nothing when a filter isn't found`() {
        val filters = sourceFilters()
        val tree = FilterTree(filters)
        val saved = listOf(
            SavedFilter.CheckBox(listOf("Completed"), value = true),
            SavedFilter.CheckBox(listOf("Missing"), value = true),
        )

        tree.restoreFully(saved) shouldBe false
        (filters[2] as Filter.CheckBox).state shouldBe false
        tree.changed.shouldBeEmpty()

        tree.restoreFully(saved.take(1)) shouldBe true
        tree.node<CheckBoxNode>("2").value shouldBe true
    }

    @Test
    fun `values set on the filters directly are read in`() {
        val filters = sourceFilters()
        val tree = FilterTree(filters)

        (filters[2] as Filter.CheckBox).state = true
        tree.readFilters()

        tree.node<CheckBoxNode>("2").value shouldBe true
        tree.changed.map { it.id } shouldContainExactly listOf("2")
        tree.isUnapplied shouldBe true
    }

    @Test
    fun `the layout tells lists apart by their filters and options, not their values`() {
        val changedValues = sourceFilters().apply { (this[2] as Filter.CheckBox).state = true }

        FilterTree(changedValues).layout shouldBe FilterTree(sourceFilters()).layout
        FilterTree(FilterList(sourceFilters().drop(1))).layout shouldNotBe FilterTree(sourceFilters()).layout
    }

    @Test
    fun `names are searched without case or Latin accents, keeping kana voicing marks`() {
        "Comédie".normalizeForSearch() shouldBe "comedie"
        "ŞŌNEN".normalizeForSearch() shouldBe "sonen"
        "ガール".normalizeForSearch() shouldBe "ガール"
        "Йога".normalizeForSearch() shouldBe "йога"
    }

    private inline fun <reified T : FilterNode> FilterTree.node(id: String): T = findNode(nodes, id) as T

    private fun findNode(nodes: List<FilterNode>, id: String): FilterNode? = nodes.firstNotNullOfOrNull {
        if (it.id == id) it else (it as? GroupNode)?.let { group -> findNode(group.children, id) }
    }
}

internal class CheckBox(name: String) : Filter.CheckBox(name)
internal class TriState(name: String) : Filter.TriState(name)
internal class Text(name: String) : Filter.Text(name)
internal class Select(name: String, values: Array<String>) : Filter.Select<String>(name, values)
internal class Sort(name: String, values: Array<String>) : Filter.Sort(name, values)
internal class Group(name: String, filters: List<Filter<*>>) : Filter.Group<Filter<*>>(name, filters)

internal fun sourceFilters() = FilterList(
    Filter.Header("Tags"),
    Group("Genres", listOf(TriState("Action"), TriState("Romance"), TriState("Comédie"))),
    CheckBox("Completed"),
    Filter.Separator(),
    Select("Status", arrayOf("Any", "Ongoing", "Completed")),
    Sort("Order by", arrayOf("Latest", "Popular", "Alphabetical")),
    Text("Author"),
)
