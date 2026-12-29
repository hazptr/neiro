package neiro.filters

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.snapshots.Snapshot
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class BrowseFiltersTest {

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var offered = "Completed"
    private val source = mockk<Source> {
        every { supportsLatest } returns false
        coEvery { getFilterList() } answers { FilterList(CheckBox(offered)) }
    }
    private val saved = SavedSearch(
        id = 1,
        sourceId = 1,
        name = "Completed",
        query = null,
        filters = listOf(SavedFilter.CheckBox(listOf("Completed"), value = true)),
        isDefault = true,
    )
    private val store = mockk<SavedFiltersStore> {
        every { subscribe(1) } returns flowOf(listOf(saved))
        every { subscribeListingOrder(1) } returns flowOf(ListingOrder.DEFAULT)
        every { getDefault(1) } returns saved
    }

    @AfterEach
    fun tearDown() = scope.cancel()

    @Test
    fun `a search the sheet can't take over whole says so`() = runBlocking<Unit> {
        val listing = BrowseSourceViewModel.Listing.Search("magic", FilterList())
        val browse = MutableStateFlow(BrowseSourceViewModel.State(listing))
        val filters = BrowseFilters(1, scope, browse, store)
        withTimeout(5_000) {
            filters.start(source)
            browse.first { it.source != null }
            filters.openEditFilter(saved)
            browse.first { it.dialog != null }
            offered = "Finished"
            filters.openFilters()
            filters.eventFlow.first() shouldBe BrowseFilters.Event.SearchNotRestored

            // It is said in the sheet, which isn't drawn yet, and not on the screen behind it
            browse.value.dialog shouldBe BrowseSourceViewModel.Dialog.Filter
            val said = async(start = CoroutineStart.UNDISPATCHED) { filters.openSheetHost() }
            val sheet = SnackbarHostState()
            filters.sheetSnackbarHost.value = sheet
            Snapshot.sendApplyNotifications()
            said.await() shouldBe sheet

            // Without a sheet there is nothing to wait for
            filters.sheetSnackbarHost.value = null
            browse.update { it.copy(dialog = null) }
            filters.openSheetHost() shouldBe null
        }
    }
}
