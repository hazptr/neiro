package neiro.home

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HomeTabsTest {

    private val tabs = listOf("library", "updates", "history", "browse", "more")

    private fun arrange(order: List<String>, hidden: Set<String> = emptySet(), current: String? = null) =
        HomeTabs.arrange(tabs, { it }, order, hidden, current)

    @Test
    fun `no saved order keeps the given order`() {
        arrange(emptyList()) shouldBe tabs
    }

    @Test
    fun `saved order sorts the tabs`() {
        arrange(listOf("browse", "library", "more", "updates", "history")) shouldBe
            listOf("browse", "library", "more", "updates", "history")
    }

    @Test
    fun `tabs missing from the order follow their neighbour`() {
        HomeTabs.arrange(tabs + "new", {
            it
        }, listOf("more", "history", "browse", "updates", "library"), emptySet(), null) shouldBe
            listOf("more", "new", "history", "browse", "updates", "library")
        HomeTabs.arrange(listOf("new") + tabs, { it }, listOf("more", "library"), emptySet(), null) shouldBe
            listOf("new", "more", "library", "updates", "history", "browse")
    }

    @Test
    fun `unknown ids and duplicates in the order are ignored`() {
        arrange(listOf("gone", "history", "history", "library", "updates", "browse", "more")) shouldBe
            listOf("history", "library", "updates", "browse", "more")
    }

    @Test
    fun `hidden tabs are left out, more never`() {
        arrange(emptyList(), hidden = setOf("updates", "more")) shouldBe listOf("library", "history", "browse", "more")
    }

    @Test
    fun `the current tab shows while it's open even when hidden`() {
        arrange(emptyList(), hidden = setOf("updates"), current = "updates") shouldBe tabs
    }

    @Test
    fun `parseOrder trims and drops empty entries`() {
        HomeTabs.parseOrder(" library, ,more,") shouldBe listOf("library", "more")
        HomeTabs.parseOrder("") shouldBe emptyList()
    }
}
