package neiro.filters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Bookmark
import mihon.icons.materialsymbols.rounded.Verified
import mihon.icons.materialsymbols.roundedfilled.Favorite
import mihon.icons.materialsymbols.roundedfilled.Star
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * What a chip on the browse screen lists.
 */
@Immutable
sealed interface BrowseListing {
    data object Popular : BrowseListing
    data object Latest : BrowseListing
    data class Saved(val savedSearch: SavedSearch) : BrowseListing
}

val BrowseListing.icon: ImageVector
    get() = when (this) {
        BrowseListing.Popular -> MaterialSymbols.RoundedFilled.Favorite

        BrowseListing.Latest -> MaterialSymbols.Rounded.Verified

        is BrowseListing.Saved -> if (savedSearch.isDefault) {
            MaterialSymbols.RoundedFilled.Star
        } else {
            MaterialSymbols.Rounded.Bookmark
        }
    }

val BrowseListing.label: String
    @Composable
    get() = when (this) {
        BrowseListing.Popular -> stringResource(MR.strings.popular)
        BrowseListing.Latest -> stringResource(MR.strings.latest)
        is BrowseListing.Saved -> savedSearch.name
    }

/**
 * The source's listings in the user's order: [savedSearches] in theirs, with Popular and Latest where [order] puts
 * them, ahead of saved searches they tie with.
 */
fun browseListings(
    savedSearches: List<SavedSearch>,
    order: ListingOrder,
    supportsLatest: Boolean,
): List<BrowseListing> {
    val ranked = buildList {
        add(Triple(order.popular, 0, BrowseListing.Popular))
        if (supportsLatest) add(Triple(order.latest, 1, BrowseListing.Latest))
        savedSearches.forEach { add(Triple(it.sortOrder, 2, BrowseListing.Saved(it))) }
    }
    return ranked.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
}

/**
 * The sort orders, by saved search id, and the listing order that put [listings] in their order. Latest keeps its
 * place in [previous] when it isn't listed.
 */
fun listingOrders(listings: List<BrowseListing>, previous: ListingOrder): Pair<Map<Long, Long>, ListingOrder> {
    var popular = previous.popular
    var latest = previous.latest
    val sortOrders = HashMap<Long, Long>()
    listings.forEachIndexed { index, listing ->
        val order = index.toLong()
        when (listing) {
            BrowseListing.Popular -> popular = order
            BrowseListing.Latest -> latest = order
            is BrowseListing.Saved -> sortOrders[listing.savedSearch.id] = order
        }
    }
    return sortOrders to ListingOrder(popular, latest)
}
