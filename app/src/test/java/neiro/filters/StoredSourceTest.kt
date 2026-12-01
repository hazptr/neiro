package neiro.filters

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class StoredSourceTest {

    private val completed = SavedFilters.encode(listOf(SavedFilter.CheckBox(listOf("Completed"), value = true)))

    private fun entry(id: Long, name: String, sortOrder: Long = 0, filters: String = completed) =
        StoredEntry(id = id, name = name, filters = filters, sortOrder = sortOrder)

    @Test
    fun `saved filters come back from what was stored`() {
        val source = StoredSource(popular = 3, latest = 0, entries = listOf(entry(5, "Done", sortOrder = 1)))

        val read = StoredSource.decode(source.encode())

        read shouldBe source
        read.searches(sourceId = 42).single() shouldBe SavedSearch(
            id = 5,
            sourceId = 42,
            name = "Done",
            query = null,
            filters = listOf(SavedFilter.CheckBox(listOf("Completed"), value = true)),
            isDefault = false,
            hidden = false,
            sortOrder = 1,
        )
        read.listingOrder() shouldBe ListingOrder(popular = 3, latest = 0)
    }

    @Test
    fun `saved filters are listed by sort order, then name, without those this version can't read`() {
        val source = StoredSource(
            entries = listOf(
                entry(1, "b", sortOrder = 2),
                entry(2, "a", sortOrder = 2),
                entry(3, "c", sortOrder = 0),
                entry(4, "future", sortOrder = 1, filters = """[{"type":"range","path":["Year"]}]"""),
            ),
        )

        source.searches(1).map { it.name } shouldContainExactly listOf("c", "a", "b")
        // Kept as stored, so a later version still has them
        StoredSource.decode(source.encode()).entries.map { it.id } shouldContainExactly listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `new saved filters go after the others and after Popular and Latest`() {
        StoredSource().nextSortOrder() shouldBe 0
        StoredSource(entries = listOf(entry(1, "a", sortOrder = 4))).nextSortOrder() shouldBe 5
        StoredSource(popular = 7, latest = 2, entries = listOf(entry(1, "a", sortOrder = 4))).nextSortOrder() shouldBe 8
    }

    @Test
    fun `names are compared ignoring the case of ASCII letters only`() {
        val source = StoredSource(entries = listOf(entry(1, "Romance"), entry(2, "Édition")))

        source.hasName("romance") shouldBe true
        source.hasName("romance", except = 1) shouldBe false
        source.hasName("édition") shouldBe false
    }

    @Test
    fun `Popular and Latest are first until they are moved`() {
        StoredSource().listingOrder() shouldBe ListingOrder.DEFAULT
        StoredSource().isEmpty() shouldBe true
        StoredSource(popular = 1, latest = 0).isEmpty() shouldBe false
    }

    @Test
    fun `stored filters that can't be read fail rather than read as none`() {
        assertThrows<IllegalArgumentException> { StoredSource.decode("{not json") }
        StoredSource.read("{not json") shouldBe StoredSource()
    }
}
