package neiro.history

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HistorySelectionTest {

    private val listed = listOf(5L, 3L, 9L, 1L, 7L)
    private val selection = HistorySelection()

    @Test
    fun `a tap picks and drops`() {
        selection.toggle(3)
        selection.toggle(9)
        selection.ids shouldBe setOf(3L, 9L)
        selection.toggle(3)
        selection.toggle(9)
        selection.isOn shouldBe false
    }

    @Test
    fun `holding a second one picks those between, either way`() {
        selection.hold(1, listed)
        selection.ids shouldBe setOf(1L)
        selection.hold(3, listed)
        selection.ids shouldBe setOf(3L, 9L, 1L)
        selection.hold(7, listed)
        selection.ids shouldBe setOf(3L, 9L, 1L, 7L)
    }

    @Test
    fun `holding after dropping the last one picks only that`() {
        selection.toggle(5)
        selection.toggle(9)
        selection.toggle(9)
        selection.hold(7, listed)
        selection.ids shouldBe setOf(5L, 7L)
    }

    @Test
    fun `all, the others, and those still listed`() {
        selection.toggle(3)
        selection.invert(listed)
        selection.ids shouldBe setOf(5L, 9L, 1L, 7L)
        selection.keep(listOf(9L, 7L, 3L))
        selection.ids shouldBe setOf(9L, 7L)
        selection.all(listed)
        selection.ids shouldBe listed.toSet()
        selection.keep(emptyList())
        selection.isOn shouldBe false
    }
}
