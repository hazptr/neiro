package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LockedDownloadsTest {

    private val hidden = setOf("h1", "h2")

    private fun reorder(queue: List<String>, shown: List<String>) =
        LockedDownloads.keepHiddenSlots(queue, shown, { it }) { it in hidden }

    @Test
    fun `hidden downloads keep their slots`() {
        reorder(listOf("a", "h1", "b", "c", "h2"), listOf("c", "a", "b")) shouldBe listOf("c", "h1", "a", "b", "h2")
    }

    @Test
    fun `moving a download to the top leaves a hidden first one first`() {
        reorder(listOf("h1", "a", "b"), listOf("b", "a")) shouldBe listOf("h1", "b", "a")
    }

    @Test
    fun `downloads queued since the screen read the queue follow the shown ones`() {
        reorder(listOf("a", "h1", "b", "new"), listOf("b", "a")) shouldBe listOf("b", "h1", "a", "new")
    }

    @Test
    fun `downloads gone from the queue are dropped`() {
        reorder(listOf("a", "h1"), listOf("gone", "a")) shouldBe listOf("a", "h1")
    }

    @Test
    fun `without hidden downloads the order is the shown one`() {
        reorder(listOf("a", "b", "c"), listOf("c", "b", "a")) shouldBe listOf("c", "b", "a")
    }
}
