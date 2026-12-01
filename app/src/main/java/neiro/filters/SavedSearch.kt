package neiro.filters

/**
 * Filters, and a query, saved under a name for one source.
 *
 * @property id unique among the source's saved filters and never given to others, so undoing a delete and tracking
 * what is shown survive renames and edits.
 * @property hidden whether the browse screen leaves out its chip.
 */
data class SavedSearch(
    val id: Long,
    val sourceId: Long,
    val name: String,
    val query: String?,
    val filters: List<SavedFilter>,
    val isDefault: Boolean,
    val hidden: Boolean = false,
    val sortOrder: Long = 0,
)

/**
 * Where a source's Popular and Latest go among its saved filters, in the order space of their [SavedSearch.sortOrder].
 */
data class ListingOrder(val popular: Long, val latest: Long) {
    companion object {
        /**
         * Popular and Latest before every saved filter.
         */
        val DEFAULT = ListingOrder(popular = -2, latest = -1)
    }
}

/**
 * This deleted saved search as it can come back: no longer the default when its source has another, and named by
 * [alternativeName] for the first attempt, counting from 1, whose name none of [takenNames] has, ignoring the case of
 * ASCII letters, when its own is taken.
 */
fun SavedSearch.undeleted(
    takenNames: Collection<String>,
    hasDefault: Boolean,
    alternativeName: (attempt: Int) -> String,
): SavedSearch {
    fun isTaken(candidate: String) = takenNames.any { it.equalsIgnoreAsciiCase(candidate) }
    val freeName = if (isTaken(name)) {
        generateSequence(1) { it + 1 }.map(alternativeName).first { !isTaken(it) }
    } else {
        name
    }
    return copy(name = freeName, isDefault = isDefault && !hasDefault)
}

/**
 * Whether the names are the same ignoring the case of ASCII letters only, as Mihon's database compares names.
 */
internal fun String.equalsIgnoreAsciiCase(other: String): Boolean {
    return length == other.length && indices.all { this[it].lowercaseAscii() == other[it].lowercaseAscii() }
}

private fun Char.lowercaseAscii(): Char = if (this in 'A'..'Z') this + ('a' - 'A') else this
