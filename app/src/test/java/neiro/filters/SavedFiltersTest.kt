package neiro.filters

import eu.kanade.tachiyomi.source.model.Filter
import eu.kanade.tachiyomi.source.model.FilterList
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class SavedFiltersTest {

    @Test
    fun `only values that differ from the defaults are saved`() {
        val filters = sourceFilters()
        filters.find<CheckBox>("Completed").state = true
        filters.find<TriState>("Genres", "Drama").state = Filter.TriState.STATE_EXCLUDE
        filters.find<Text>("Author").state = "Someone"
        filters.find<Select>("Status").state = 2
        filters.find<Sort>("Sort by").state = Filter.Sort.Selection(index = 1, ascending = true)

        save(sourceFilters(), sourceFilters()).shouldBeEmpty()
        save(filters, sourceFilters()) shouldBe listOf(
            SavedFilter.CheckBox(listOf("Completed"), value = true),
            SavedFilter.TriState(listOf("Genres", "Drama"), value = Filter.TriState.STATE_EXCLUDE),
            SavedFilter.Text(listOf("Author"), value = "Someone"),
            SavedFilter.Select(listOf("Status"), value = "Completed", index = 2),
            SavedFilter.Sort(listOf("Sort by"), value = SavedFilter.Sort.Selection("Latest", 1, ascending = true)),
        )
    }

    @Test
    fun `restore sets every saved value`() {
        val filters = sourceFilters()
        filters.find<CheckBox>("Completed").state = true
        filters.find<TriState>("Genres", "Drama").state = Filter.TriState.STATE_EXCLUDE
        filters.find<Text>("Author").state = "Someone"
        filters.find<Select>("Status").state = 2
        filters.find<Sort>("Sort by").state = null
        val saved = save(filters, sourceFilters())

        val restored = sourceFilters()
        SavedFilters.restore(saved, SavedFilters.index(restored)) shouldBe 0

        restored.states() shouldBe filters.states()
    }

    @Test
    fun `restore matches filters the source reordered or inserted`() {
        val filters = sourceFilters()
        filters.find<TriState>("Genres", "Comedy").state = Filter.TriState.STATE_INCLUDE
        filters.find<Select>("Status").state = 2
        val saved = save(filters, sourceFilters())

        val changed = FilterList(
            Select("Status", arrayOf("Any", "Hiatus", "Ongoing", "Completed")),
            CheckBox("Status"),
            Group(
                "Genres",
                listOf(TriState("Comedy"), TriState("Adventure"), TriState("Action"), TriState("Drama")),
            ),
        )
        SavedFilters.restore(saved, SavedFilters.index(changed)) shouldBe 0

        changed.find<TriState>("Genres", "Comedy").state shouldBe Filter.TriState.STATE_INCLUDE
        changed.find<TriState>("Genres", "Adventure").state shouldBe Filter.TriState.STATE_IGNORE
        changed.find<CheckBox>("Status").state shouldBe false
        changed.find<Select>("Status").state shouldBe 3
    }

    @Test
    fun `a list the source fetched later matches once it has grown`() {
        val fetched = { FilterList(Filter.Header("Press reset to load the genres")) }
        val grown = {
            FilterList(
                Group("Genres", List(300) { TriState("Genre $it") }),
                Select("Status", arrayOf("Any", "Ongoing")),
            )
        }
        val filters = grown()
        filters.find<TriState>("Genres", "Genre 12").state = Filter.TriState.STATE_INCLUDE
        filters.find<Select>("Status").state = 1

        // Saved before the source fetched its list: only what the user set counts
        val saved = save(filters, fetched())
        saved shouldBe listOf(
            SavedFilter.TriState(listOf("Genres", "Genre 12"), value = Filter.TriState.STATE_INCLUDE),
            SavedFilter.Select(listOf("Status"), value = "Ongoing", index = 1),
        )

        SavedFilters.restore(saved, SavedFilters.index(fetched())) shouldBe 2

        val restored = grown()
        SavedFilters.restore(saved, SavedFilters.index(restored)) shouldBe 0
        restored.states() shouldBe filters.states()
    }

    @Test
    fun `filters missing from the defaults are kept only when set`() {
        val filters = FilterList(
            CheckBox("On"),
            CheckBox("Off"),
            TriState("Ignored"),
            Text("Empty"),
            Text("Typed"),
            Select("First", arrayOf("Any", "Other")),
            Select("Second", arrayOf("Any", "Other")),
            Sort("Unsorted", arrayOf("Name"), null),
            Sort("Sorted", arrayOf("Name"), Filter.Sort.Selection(0, true)),
        )
        filters.find<CheckBox>("On").state = true
        filters.find<Text>("Typed").state = "x"
        filters.find<Select>("Second").state = 1

        save(filters, FilterList()) shouldBe listOf(
            SavedFilter.CheckBox(listOf("On"), value = true),
            SavedFilter.Text(listOf("Typed"), value = "x"),
            SavedFilter.Select(listOf("Second"), value = "Other", index = 1),
            SavedFilter.Sort(listOf("Sorted"), value = SavedFilter.Sort.Selection("Name", 0, ascending = true)),
        )
    }

    @Test
    fun `a renamed option is reported and left at its default`() {
        val filters = sourceFilters()
        filters.find<Select>("Status").state = 2
        filters.find<Sort>("Sort by").state = Filter.Sort.Selection(index = 1, ascending = false)
        val saved = save(filters, sourceFilters())

        val renamed = FilterList(
            Select("Status", arrayOf("Any", "Ongoing", "Finished")),
            Sort("Sort by", arrayOf("Popular", "Newest"), Filter.Sort.Selection(0, false)),
        )
        SavedFilters.restore(saved, SavedFilters.index(renamed)) shouldBe 2

        renamed.find<Select>("Status").state shouldBe 0
        renamed.find<Sort>("Sort by").state shouldBe Filter.Sort.Selection(0, false)
    }

    @Test
    fun `a full restore sets nothing unless every saved value fits`() {
        val filters = sourceFilters()
        filters.find<CheckBox>("Completed").state = true
        filters.find<Select>("Status").state = 2
        filters.find<Sort>("Sort by").state = Filter.Sort.Selection(index = 1, ascending = true)
        val saved = save(filters, sourceFilters())

        val renamed = FilterList(
            CheckBox("Completed"),
            Select("Status", arrayOf("Any", "Ongoing", "Finished")),
            Sort("Sort by", arrayOf("Popular", "Latest"), Filter.Sort.Selection(0, false)),
        )
        val before = renamed.states()
        SavedFilters.restoreFully(saved, SavedFilters.index(renamed)) shouldBe false
        renamed.states() shouldBe before

        val missing = FilterList(Select("Status", arrayOf("Any", "Ongoing", "Completed")))
        SavedFilters.restoreFully(saved, SavedFilters.index(missing)) shouldBe false
        missing.find<Select>("Status").state shouldBe 0

        val same = sourceFilters()
        SavedFilters.restoreFully(saved, SavedFilters.index(same)) shouldBe true
        same.states() shouldBe filters.states()
    }

    @Test
    fun `options sharing a label are told apart by index`() {
        val defaults = {
            FilterList(
                Select("Year", arrayOf("Any", "2020", "Other", "2020")),
                Sort("Sort by", arrayOf("Date", "Name", "Date"), null),
            )
        }
        val filters = defaults()
        filters.find<Select>("Year").state = 3
        filters.find<Sort>("Sort by").state = Filter.Sort.Selection(2, ascending = true)
        val saved = save(filters, defaults())

        val same = defaults()
        SavedFilters.restore(saved, SavedFilters.index(same)) shouldBe 0
        same.find<Select>("Year").state shouldBe 3
        same.find<Sort>("Sort by").state shouldBe Filter.Sort.Selection(2, true)

        // The label is unique now, so it wins over the old index
        val deduplicated = FilterList(
            Select("Year", arrayOf("Any", "2020", "Other")),
            Sort("Sort by", arrayOf("Name", "Date"), null),
        )
        SavedFilters.restore(saved, SavedFilters.index(deduplicated)) shouldBe 0
        deduplicated.find<Select>("Year").state shouldBe 1
        deduplicated.find<Sort>("Sort by").state shouldBe Filter.Sort.Selection(1, true)

        // Still shared, but the old index holds another label: the first match
        val shifted = FilterList(
            Select("Year", arrayOf("2020", "Any", "2020", "Other")),
            Sort("Sort by", arrayOf("Date", "Date", "Name"), null),
        )
        SavedFilters.restore(saved, SavedFilters.index(shifted)) shouldBe 0
        shifted.find<Select>("Year").state shouldBe 0
        shifted.find<Sort>("Sort by").state shouldBe Filter.Sort.Selection(0, true)
    }

    @Test
    fun `missing filters and changed types are reported and the rest applied`() {
        val filters = sourceFilters()
        filters.find<CheckBox>("Completed").state = true
        filters.find<TriState>("Genres", "Action").state = Filter.TriState.STATE_INCLUDE
        filters.find<Text>("Author").state = "Someone"
        val saved = save(filters, sourceFilters())

        val fewer = FilterList(
            TriState("Completed"),
            Group("Genres", listOf(TriState("Drama"))),
            Text("Author"),
        )
        SavedFilters.restore(saved, SavedFilters.index(fewer)) shouldBe 2

        fewer.find<TriState>("Completed").state shouldBe Filter.TriState.STATE_IGNORE
        fewer.find<Text>("Author").state shouldBe "Someone"
    }

    @Test
    fun `duplicate names are told apart by occurrence`() {
        val defaults = {
            FilterList(
                Group("Tags", listOf(TriState("Magic"), CheckBox("Magic"), TriState("Magic"))),
            )
        }
        val filters = defaults()
        filters.find<TriState>("Tags", "Magic", occurrence = 1).state = Filter.TriState.STATE_EXCLUDE

        val saved = save(filters, defaults())
        saved shouldBe listOf(
            SavedFilter.TriState(listOf("Tags", "Magic"), occurrence = 1, value = Filter.TriState.STATE_EXCLUDE),
        )

        val inserted = FilterList(
            Group(
                "Tags",
                listOf(CheckBox("Magic"), TriState("Magic"), Filter.Separator(), TriState("Magic"), CheckBox("Magic")),
            ),
        )
        SavedFilters.restore(saved, SavedFilters.index(inserted)) shouldBe 0
        inserted.find<TriState>("Tags", "Magic", occurrence = 0).state shouldBe Filter.TriState.STATE_IGNORE
        inserted.find<TriState>("Tags", "Magic", occurrence = 1).state shouldBe Filter.TriState.STATE_EXCLUDE

        val single = FilterList(Group("Tags", listOf(TriState("Magic"))))
        SavedFilters.restore(saved, SavedFilters.index(single)) shouldBe 1
    }

    @Test
    fun `groups are part of the path`() {
        val defaults = {
            FilterList(
                Group("Include", listOf(CheckBox("Action"))),
                Group("Exclude", listOf(Group("Strict", listOf(CheckBox("Action"))))),
                CheckBox("Action"),
            )
        }
        val filters = defaults()
        filters.find<CheckBox>("Exclude", "Strict", "Action").state = true

        val saved = save(filters, defaults())
        saved shouldBe listOf(SavedFilter.CheckBox(listOf("Exclude", "Strict", "Action"), value = true))

        val restored = defaults()
        SavedFilters.restore(saved, SavedFilters.index(restored)) shouldBe 0
        restored.states() shouldBe filters.states()

        SavedFilters.restore(saved, SavedFilters.index(FilterList(CheckBox("Action")))) shouldBe 1
    }

    @Test
    fun `select options that aren't strings are saved by their label`() {
        class Option(val label: String) {
            override fun toString() = label
        }
        class OptionSelect : Filter.Select<Option>("Type", arrayOf(Option("Manga"), Option("Manhwa")))

        val filters = FilterList(OptionSelect())
        (filters.first() as OptionSelect).state = 1

        val saved = save(filters, FilterList(OptionSelect()))
        saved shouldBe listOf(SavedFilter.Select(listOf("Type"), value = "Manhwa", index = 1))

        val restored = FilterList(OptionSelect())
        SavedFilters.restore(saved, SavedFilters.index(restored)) shouldBe 0
        (restored.first() as OptionSelect).state shouldBe 1
    }

    @Test
    fun `sameValues ignores order and option positions`() {
        val a = listOf(
            SavedFilter.CheckBox(listOf("Completed"), value = true),
            SavedFilter.Select(listOf("Status"), value = "Ongoing", index = 1),
            SavedFilter.Sort(listOf("Sort by"), value = SavedFilter.Sort.Selection("Latest", 1, ascending = false)),
        )
        val moved = listOf(
            SavedFilter.Sort(listOf("Sort by"), value = SavedFilter.Sort.Selection("Latest", 0, ascending = false)),
            SavedFilter.Select(listOf("Status"), value = "Ongoing", index = 2),
            SavedFilter.CheckBox(listOf("Completed"), value = true),
        )

        SavedFilters.sameValues(a, moved) shouldBe true
        SavedFilters.sameValues(a, a.drop(1)) shouldBe false
        SavedFilters.sameValues(
            a,
            moved.map {
                if (it is SavedFilter.Select) it.copy(value = "Completed") else it
            },
        ) shouldBe
            false
    }

    @Test
    fun `an index reads the values its list has at the time`() {
        val filters = sourceFilters()
        val index = SavedFilters.index(filters)
        val defaults = SavedFilters.defaults(sourceFilters())

        SavedFilters.diff(index, defaults).shouldBeEmpty()

        filters.find<TriState>("Genres", "Drama").state = Filter.TriState.STATE_INCLUDE
        SavedFilters.diff(index, defaults) shouldBe listOf(
            SavedFilter.TriState(listOf("Genres", "Drama"), value = Filter.TriState.STATE_INCLUDE),
        )
    }

    @Test
    fun `defaults keep the values the list had when read`() {
        val fresh = sourceFilters()
        val defaults = SavedFilters.defaults(fresh)
        fresh.find<CheckBox>("Completed").state = true

        SavedFilters.diff(SavedFilters.index(fresh), defaults) shouldBe
            listOf(SavedFilter.CheckBox(listOf("Completed"), value = true))
    }

    @Test
    fun `values carried onto a list that grew keep the user's ticks`() {
        val short = {
            FilterList(
                Filter.Header("Press reset to load the tags"),
                CheckBox("Completed"),
                Select("Status", arrayOf("Any", "Ongoing")),
            )
        }
        val current = short()
        current.find<CheckBox>("Completed").state = true
        current.find<Select>("Status").state = 1

        val grown = FilterList(
            CheckBox("Completed"),
            Group("Tags", List(300) { TriState("Tag $it") }),
            Select("Status", arrayOf("Any", "Hiatus", "Ongoing")),
        )
        SavedFilters.restore(save(current, short()), SavedFilters.index(grown)) shouldBe 0

        grown.find<CheckBox>("Completed").state shouldBe true
        grown.find<Select>("Status").state shouldBe 2
        grown.find<TriState>("Tags", "Tag 0").state shouldBe Filter.TriState.STATE_IGNORE
    }

    @Test
    fun `the json is a plain list with the type and only non-default fields`() {
        val saved = listOf(
            SavedFilter.CheckBox(listOf("Completed"), value = true),
            SavedFilter.TriState(listOf("Tags", "Magic"), occurrence = 1, value = 2),
            SavedFilter.Text(listOf("Author"), value = "Someone"),
            SavedFilter.Select(listOf("Status"), value = "Completed", index = 2),
            SavedFilter.Sort(listOf("Sort by"), value = SavedFilter.Sort.Selection("Latest", 1, ascending = true)),
            SavedFilter.Sort(listOf("Order"), value = null),
        )

        val json = SavedFilters.encode(saved)

        json shouldBe """
            [
            {"type":"checkbox","path":["Completed"],"value":true},
            {"type":"tristate","path":["Tags","Magic"],"occurrence":1,"value":2},
            {"type":"text","path":["Author"],"value":"Someone"},
            {"type":"select","path":["Status"],"value":"Completed","index":2},
            {"type":"sort","path":["Sort by"],"value":{"label":"Latest","index":1,"ascending":true}},
            {"type":"sort","path":["Order"],"value":null}
            ]
        """.trimIndent().replace("\n", "")
        SavedFilters.decode(json) shouldBe saved
    }

    @Test
    fun `decode ignores fields it doesn't know`() {
        SavedFilters.decode("""[{"type":"checkbox","path":["Completed"],"value":true,"hint":"new"}]""") shouldBe
            listOf(SavedFilter.CheckBox(listOf("Completed"), value = true))
    }

    @Test
    fun `decode refuses what it can't read`() {
        listOf(
            """[{"type":"slider","path":["Year"],"value":3}]""",
            """[{"type":"checkbox","path":["Completed"]}]""",
            """{"version":1,"filters":[]}""",
            "",
        ).forEach {
            assertThrows<IllegalArgumentException> { SavedFilters.decode(it) }
        }
    }

    @Test
    fun `an index gives each filter with a value its key`() {
        val filters = FilterList(CheckBox("Magic"), Filter.Header("Magic"), CheckBox("Magic"))
        val index = SavedFilters.index(filters)

        index.keyOf(filters[2]) shouldBe SavedFilters.Key(SavedFilter.CheckBox::class, listOf("Magic"), 1)
        index.keyOf(filters[1]) shouldBe null
        SavedFilters.keyOf(SavedFilter.CheckBox(listOf("Magic"), occurrence = 1, value = true)) shouldBe
            index.keyOf(filters[2])
    }

    private fun save(filters: FilterList, defaults: FilterList): List<SavedFilter> {
        return SavedFilters.diff(SavedFilters.index(filters), SavedFilters.defaults(defaults))
    }

    private fun sourceFilters() = FilterList(
        Filter.Header("Filters"),
        CheckBox("Completed"),
        Filter.Separator(),
        Group("Genres", listOf(TriState("Action"), TriState("Comedy"), TriState("Drama"))),
        Text("Author"),
        Select("Status", arrayOf("Any", "Ongoing", "Completed")),
        Sort("Sort by", arrayOf("Popular", "Latest"), Filter.Sort.Selection(0, false)),
    )

    private class CheckBox(name: String) : Filter.CheckBox(name)
    private class TriState(name: String) : Filter.TriState(name)
    private class Text(name: String) : Filter.Text(name)
    private class Select(name: String, values: Array<String>) : Filter.Select<String>(name, values)
    private class Sort(name: String, values: Array<String>, state: Filter.Sort.Selection?) :
        Filter.Sort(name, values, state)
    private class Group(name: String, filters: List<Filter<*>>) : Filter.Group<Filter<*>>(name, filters)

    private inline fun <reified T : Filter<*>> FilterList.find(vararg path: String, occurrence: Int = 0): T {
        var filters: List<Filter<*>> = this
        path.dropLast(1).forEach { group ->
            filters = filters.filterIsInstance<Group>().single { it.name == group }.state
        }
        return filters.filterIsInstance<T>().filter { it.name == path.last() }[occurrence]
    }

    private fun FilterList.states(): List<Any?> {
        fun List<Filter<*>>.flatStates(): List<Any?> = flatMap { filter ->
            if (filter is Group) filter.state.flatStates() else listOf(filter.state)
        }
        return flatStates()
    }
}
