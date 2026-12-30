package neiro.library

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.category.model.Category

class HeldOrderTest {

    private val order = HeldOrder()

    private fun view(id: Long, flags: Long = 0) = Category(id, "", 0, flags)

    private fun shown(vararg sorted: Long, holds: Boolean, asked: String = "", flags: Long = 0): List<Long> =
        order.order(mapOf(view(1, flags) to sorted.toList()), asked, holds).values.single()

    @Test
    fun `while it holds known series stay, new ones go to the end and gone ones leave`() {
        shown(1, 2, 3, 4, holds = false) shouldBe listOf(1L, 2, 3, 4)
        shown(4, 1, 2, 3, holds = true) shouldBe listOf(1L, 2, 3, 4)
        shown(6, 3, 4, 5, 1, holds = true) shouldBe listOf(1L, 3, 4, 6, 5)
        shown(5, 6, 3, 4, 1, holds = true) shouldBe listOf(1L, 3, 4, 6, 5)
        shown(5, 6, 3, 4, 1, holds = false) shouldBe listOf(5L, 6, 3, 4, 1)
    }

    @Test
    fun `another search, filter or sort is shown sorted, and held from there`() {
        shown(1, 2, 3, holds = false)
        shown(3, 2, holds = true, asked = "a") shouldBe listOf(3L, 2)
        shown(2, 3, holds = true, asked = "a") shouldBe listOf(3L, 2)
        shown(2, 3, 1, holds = true) shouldBe listOf(2L, 3, 1)
        shown(1, 2, 3, holds = true, flags = 4) shouldBe listOf(1L, 2, 3)
    }

    @Test
    fun `each view has its own order, and one new since is sorted`() {
        order.order(mapOf(view(1) to listOf(1L, 2), view(2) to listOf(2L, 1)), null, holds = false)
        order.order(mapOf(view(2) to listOf(1L, 2), view(1) to listOf(2L, 1), view(3) to listOf(2L, 1)), null, true)
            .values.toList() shouldBe listOf(listOf(2L, 1), listOf(1L, 2), listOf(2L, 1))
    }

    @Test
    fun `it holds as long as any is selected`() = runTest {
        val selection = MutableStateFlow(emptySet<Long>())
        val isSeen = MutableStateFlow(true)
        order.holds(selection, isSeen).first() shouldBe false
        selection.value = setOf(1)
        order.holds(selection, isSeen).first() shouldBe true
        isSeen.value = false
        order.holds(selection, isSeen).first() shouldBe true
    }

    @Test
    fun `a tray left open holds it only while the app is seen`() = runTest {
        order.hasTray.value = true
        order.holds(MutableStateFlow(emptySet()), MutableStateFlow(true)).first() shouldBe true
        order.holds(MutableStateFlow(emptySet()), MutableStateFlow(false)).first() shouldBe false
    }

    @Test
    fun `the list keeps to its first cover while that stays with the others`() {
        HeldOrder.anchor(listOf(5, 6, 7), (1L..9).toList()) shouldBe null
        // New ones before it, and one of those in sight goes to the top
        HeldOrder.anchor(listOf(5, 6, 7), listOf(10L, 11, 7, 1, 2, 3, 4, 5, 6, 8)) shouldBe null
        HeldOrder.anchor(emptyList(), listOf(1)) shouldBe null
        HeldOrder.anchor(listOf(5, 6), listOf(6)) shouldBe null
    }

    @Test
    fun `it doesn't go along with a first cover that goes to the top`() {
        HeldOrder.anchor(listOf(5, 6, 7), listOf(5L, 1, 2, 3, 4, 6, 7, 8)) shouldBe 6
        HeldOrder.anchor(listOf(5, 6, 7), listOf(6L, 5, 1, 2, 3, 4, 7, 8)) shouldBe null
    }
}
