package neiro.filters

import eu.kanade.tachiyomi.source.model.Filter
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DefaultFiltersTest {

    private val completed = SavedFilter.CheckBox(listOf("Completed"), value = true)

    @Test
    fun `a source without a default searches with its own defaults`() {
        val filters = sourceFilters()

        applyDefaultFilters(filters, null) shouldBe false
        (filters[2] as Filter.CheckBox).state shouldBe false
    }

    @Test
    fun `a default without filters doesn't narrow the search`() {
        applyDefaultFilters(sourceFilters(), default()) shouldBe false
    }

    @Test
    fun `a default that fits sets the fresh list`() {
        val filters = sourceFilters()

        applyDefaultFilters(filters, default(completed)) shouldBe true
        (filters[2] as Filter.CheckBox).state shouldBe true
    }

    @Test
    fun `a default with a filter the source lacks leaves the list at its own defaults`() {
        val filters = sourceFilters()
        val missing = SavedFilter.TriState(listOf("Genres", "Missing"), value = Filter.TriState.STATE_INCLUDE)

        applyDefaultFilters(filters, default(completed, missing)) shouldBe false
        (filters[2] as Filter.CheckBox).state shouldBe false
    }

    private fun default(vararg filters: SavedFilter) = SavedSearch(
        id = 1L,
        sourceId = 1L,
        name = "Default",
        query = "ignored",
        filters = filters.toList(),
        isDefault = true,
    )
}
