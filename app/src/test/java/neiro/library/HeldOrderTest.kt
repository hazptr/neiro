package neiro.library

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.category.model.Category

@OptIn(ExperimentalCoroutinesApi::class)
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
    fun `back at a tray, the first list since is sorted and later ones are held`() = runTest(
        UnconfinedTestDispatcher(),
    ) {
        val stored = MutableStateFlow(listOf(1L, 2, 3))
        val isRead = MutableStateFlow(true)
        val isSeen = MutableStateFlow(true)
        var shown = emptyList<Long>()
        // As in the library: what is stored is read again only a while after the return
        val library = stored.map { list -> list.also { isRead.first { it } } }
        backgroundScope.launch {
            order.sinceReturn(library, isSeen).distinctUntilChanged()
                .combine(order.holds(MutableStateFlow(emptySet()), isSeen)) { (returns, list), holds ->
                    order.order(mapOf(view(1) to list), returns, holds).values.single()
                }
                .collect { shown = it }
        }
        fun leave(update: () -> Unit) {
            isSeen.value = false
            isRead.value = false
            update()
            isSeen.value = true
            isRead.value = true
        }
        order.hasTray.value = true
        stored.value = listOf(3L, 1, 2)
        shown shouldBe listOf(1L, 2, 3)
        leave { stored.value = listOf(2L, 3, 1) }
        shown shouldBe listOf(2L, 3, 1)
        stored.value = listOf(1L, 2, 3)
        shown shouldBe listOf(2L, 3, 1)

        // Nothing new meanwhile
        leave {}
        shown shouldBe listOf(1L, 2, 3)
        stored.value = listOf(3L, 1, 2)
        shown shouldBe listOf(1L, 2, 3)
        leave { stored.value = listOf(2L, 1, 3) }
        shown shouldBe listOf(2L, 1, 3)
    }

    @Test
    fun `without a tray the library isn't read anew`() = runTest(UnconfinedTestDispatcher()) {
        val isSeen = MutableStateFlow(true)
        var reads = 0
        backgroundScope.launch { order.sinceReturn(flow<Unit> { reads++ }, isSeen).collect() }
        isSeen.value = false
        isSeen.value = true
        reads shouldBe 1
    }

    @Test
    fun `starting and resuming is one return`() = runTest(UnconfinedTestDispatcher()) {
        var reads = 0
        val isSeen = MutableSharedFlow<Boolean>()
        backgroundScope.launch { order.sinceReturn(flow<Unit> { reads++ }, isSeen).collect() }
        isSeen.emit(true)
        order.hasTray.value = true
        // Paused by a window over it, and back
        isSeen.emit(true)
        reads shouldBe 1
        isSeen.emit(false)
        isSeen.emit(true)
        isSeen.emit(true)
        reads shouldBe 2
    }

    @Test
    fun `with a tray the list keeps to its series`() {
        HeldOrder.anchor(listOf(5, 6, 7), listOf(5L, 1, 2, 3, 4, 6, 7, 8), open = 7) shouldBe 7
        HeldOrder.anchor(listOf(5, 6, 7), listOf(6L, 7, 1, 2, 5), open = 5) shouldBe 5
        HeldOrder.anchor(listOf(5, 6, 7), listOf(1L, 5, 6, 7), open = 6) shouldBe null
        HeldOrder.anchor(listOf(5, 6, 7), listOf(1L, 5, 6), open = 7) shouldBe null
    }

    @Test
    fun `in a grid it keeps to it when one in sight goes to another row`() {
        val seen = listOf<Long>(4, 5, 6, 7, 8, 9)
        fun anchor(open: Long, vararg before: Long) = HeldOrder.anchor(seen, before.toList() + seen, open, span = 3)
        anchor(open = 9, 1, 2, 3) shouldBe null
        // One more before them: the last of a row goes to the next
        anchor(open = 9, 10, 1, 2, 3) shouldBe 9
        anchor(open = 6, 10, 1, 2, 3) shouldBe 6
        anchor(open = 8, 10, 1, 2, 3) shouldBe 8
        anchor(open = 9, 12, 11, 10, 1, 2, 3) shouldBe null
        // The first under the bar and the open one keep their rows, the one the list keeps to goes to the top
        HeldOrder.anchor(seen, listOf(7L, 1, 2, 3, 4, 5, 6, 8, 9), open = 8, span = 3) shouldBe 8
        // The first is gone
        HeldOrder.anchor(seen, listOf(1L, 2, 3) + seen.drop(1), open = 7, span = 3) shouldBe 7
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
