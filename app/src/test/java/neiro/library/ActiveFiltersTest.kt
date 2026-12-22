package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR

class ActiveFiltersTest {

    private val unread = FilterLabel.Res(MR.strings.action_filter_unread)
    private val bookmarked = FilterLabel.Res(MR.strings.action_filter_bookmarked)
    private val tracker = FilterLabel.Name("Tracker")

    @Test
    fun `only filters that are on count, in order, excluding ones marked`() {
        activeFilters(
            listOf(
                unread to TriState.ENABLED_IS,
                tracker to TriState.DISABLED,
                bookmarked to TriState.ENABLED_NOT,
            ),
        ) shouldBe listOf(ActiveFilter(unread, excluded = false), ActiveFilter(bookmarked, excluded = true))
    }

    @Test
    fun `no filters on is an empty list`() {
        activeFilters(listOf(unread to TriState.DISABLED, tracker to TriState.DISABLED)) shouldBe emptyList()
    }
}
