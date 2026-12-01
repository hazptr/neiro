package neiro.filters

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel.Listing
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import neiro.filters.BrowseFilters.SearchContent
import neiro.filters.BrowseFilters.State
import org.junit.jupiter.api.Test

class BrowseFiltersStateTest {

    private val completed = savedSearch(1L, "Completed", null, SavedFilter.CheckBox(listOf("Completed"), value = true))
    private val ongoing = savedSearch(
        2L,
        "Ongoing magic",
        "magic",
        SavedFilter.Select(listOf("Status"), value = "Ongoing", index = 1),
    )

    private fun searched(query: String?, vararg filters: SavedFilter) = State(
        listing = Listing.Search(query, FilterList()),
        applied = SearchContent(query, filters.toList()),
        savedSearches = listOf(completed, ongoing),
    )

    @Test
    fun `the saved filters matching what is shown are active`() {
        searched(null, *completed.filters.toTypedArray()).activeSavedSearch shouldBe completed
        searched("magic", *ongoing.filters.toTypedArray()).activeSavedSearch shouldBe ongoing
    }

    @Test
    fun `saved filters searched with stay active whatever the search ended up with`() {
        val partial = searched(null).copy(appliedSavedId = completed.id)
        partial.activeSavedSearch shouldBe completed

        val twin = savedSearch(3L, "Twin", null, *completed.filters.toTypedArray())
        searched(null, *completed.filters.toTypedArray())
            .copy(appliedSavedId = twin.id, savedSearches = listOf(completed, twin))
            .activeSavedSearch shouldBe twin
    }

    @Test
    fun `deleted saved filters searched with leave nothing active`() {
        searched(null, *completed.filters.toTypedArray())
            .copy(appliedSavedId = 9L)
            .activeSavedSearch
            .shouldBeNull()
    }

    @Test
    fun `an option the source moved still matches by its label`() {
        searched("magic", SavedFilter.Select(listOf("Status"), value = "Ongoing", index = 3))
            .activeSavedSearch shouldBe ongoing
    }

    @Test
    fun `nothing is active for another query, other filters or Popular`() {
        searched(" magic ", *ongoing.filters.toTypedArray()).activeSavedSearch.shouldBeNull()
        searched(null, *ongoing.filters.toTypedArray()).activeSavedSearch.shouldBeNull()
        searched(null).activeSavedSearch.shouldBeNull()
        State(Listing.Popular, savedSearches = listOf(completed)).activeSavedSearch.shouldBeNull()
    }

    @Test
    fun `hidden saved filters have no chip unless they are active`() {
        val hidden = completed.copy(hidden = true)
        val state = searched("magic", *ongoing.filters.toTypedArray()).copy(savedSearches = listOf(hidden, ongoing))

        state.chipListings shouldBe listOf(BrowseListing.Popular, BrowseListing.Saved(ongoing))
        searched(null, *completed.filters.toTypedArray())
            .copy(savedSearches = listOf(hidden, ongoing))
            .chipListings shouldBe
            listOf(BrowseListing.Popular, BrowseListing.Saved(hidden), BrowseListing.Saved(ongoing))
    }

    @Test
    fun `a search started from saved filters is searched within them, by id, whatever it ended up with`() {
        searched("magic").copy(withinSavedId = ongoing.id).withinSavedSearch shouldBe ongoing
        searched(null, *completed.filters.toTypedArray()).withinSavedSearch.shouldBeNull()
        searched("magic").copy(withinSavedId = 9L).withinSavedSearch.shouldBeNull()
    }

    @Test
    fun `saving captures saved filters against the current list, which clears their mark`() {
        State(Listing.Popular)
            .withRestore(completed.id, complete = false)
            .withRestore(completed.id, complete = true)
            .partlyRestoredIds shouldBe emptySet()
    }

    @Test
    fun `saved filters stay marked from a partial restore until a complete one`() {
        val partial = State(Listing.Popular).withRestore(completed.id, complete = false)
        partial.partlyRestoredIds shouldBe setOf(completed.id)

        val other = partial.withRestore(ongoing.id, complete = true)
        other.partlyRestoredIds shouldBe setOf(completed.id)

        other.withRestore(completed.id, complete = true).partlyRestoredIds shouldBe emptySet()
    }

    @Test
    fun `filtering always changes what Popular shows, a search only with another query`() {
        State(Listing.Popular).filterAlwaysChanges shouldBe true
        searched("magic").filterAlwaysChanges shouldBe false
        searched("magic").copy(listing = Listing.Search("magic!", FilterList())).filterAlwaysChanges shouldBe true
    }

    private fun savedSearch(id: Long, name: String, query: String?, vararg filters: SavedFilter) = SavedSearch(
        id = id,
        sourceId = 1L,
        name = name,
        query = query,
        filters = filters.toList(),
        isDefault = false,
    )
}
