package neiro.filters

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BrowseListingTest {

    private val action = savedSearch(1L, "Action", sortOrder = 0)
    private val romance = savedSearch(2L, "Romance", sortOrder = 1)
    private val comedy = savedSearch(3L, "Comedy", sortOrder = 2)
    private val saved = listOf(action, romance, comedy)

    @Test
    fun `by default Popular and Latest come before the saved filters`() {
        browseListings(saved, ListingOrder.DEFAULT, supportsLatest = true) shouldContainExactly listOf(
            BrowseListing.Popular,
            BrowseListing.Latest,
            BrowseListing.Saved(action),
            BrowseListing.Saved(romance),
            BrowseListing.Saved(comedy),
        )
    }

    @Test
    fun `Popular and Latest go where their order puts them among the saved filters`() {
        browseListings(saved, ListingOrder(popular = 2, latest = 5), supportsLatest = true) shouldContainExactly
            listOf(
                BrowseListing.Saved(action),
                BrowseListing.Saved(romance),
                BrowseListing.Popular,
                BrowseListing.Saved(comedy),
                BrowseListing.Latest,
            )
    }

    @Test
    fun `Latest is left out for a source without it`() {
        browseListings(saved, ListingOrder.DEFAULT, supportsLatest = false).first() shouldBe BrowseListing.Popular
        browseListings(saved, ListingOrder.DEFAULT, supportsLatest = false).contains(BrowseListing.Latest) shouldBe
            false
    }

    @Test
    fun `a new order gives everything its position`() {
        val listings = listOf(
            BrowseListing.Saved(comedy),
            BrowseListing.Latest,
            BrowseListing.Saved(action),
            BrowseListing.Popular,
            BrowseListing.Saved(romance),
        )

        val (sortOrders, listingOrder) = listingOrders(listings, ListingOrder.DEFAULT)

        sortOrders shouldBe mapOf(comedy.id to 0L, action.id to 2L, romance.id to 4L)
        listingOrder shouldBe ListingOrder(popular = 3, latest = 1)
    }

    @Test
    fun `an order read back gives the same listings`() {
        val listings = listOf(
            BrowseListing.Saved(romance),
            BrowseListing.Popular,
            BrowseListing.Saved(comedy),
            BrowseListing.Latest,
            BrowseListing.Saved(action),
        )
        val (sortOrders, listingOrder) = listingOrders(listings, ListingOrder.DEFAULT)
        val reordered = saved.map { it.copy(sortOrder = sortOrders.getValue(it.id)) }.sortedBy { it.sortOrder }

        browseListings(reordered, listingOrder, supportsLatest = true).map { it.key } shouldContainExactly
            listings.map { it.key }
    }

    @Test
    fun `Latest keeps its place when the source doesn't list it`() {
        val (_, listingOrder) = listingOrders(
            listOf(BrowseListing.Saved(action), BrowseListing.Popular),
            ListingOrder(popular = -2, latest = 7),
        )

        listingOrder shouldBe ListingOrder(popular = 1, latest = 7)
    }

    private val BrowseListing.key: Any
        get() = (this as? BrowseListing.Saved)?.savedSearch?.id ?: this

    private fun savedSearch(id: Long, name: String, sortOrder: Long) = SavedSearch(
        id = id,
        sourceId = 1L,
        name = name,
        query = null,
        filters = emptyList(),
        isDefault = false,
        sortOrder = sortOrder,
    )
}
