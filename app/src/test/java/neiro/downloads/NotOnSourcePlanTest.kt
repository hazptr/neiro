package neiro.downloads

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class NotOnSourcePlanTest {

    private fun chapter(
        id: Long,
        number: String?,
        vararg groups: String,
        volume: String? = null,
        language: String? = null,
        name: String = "Chapter $number",
        order: Long = 0,
    ) = Chapter.create().copy(
        id = id,
        url = "/c/$id",
        name = name,
        number = number,
        volume = volume,
        language = language,
        scanlators = groups.toList(),
        sourceOrder = order,
    )

    @Test
    fun `a name another rename or an existing folder has drops the pair`() {
        val a = chapter(1, "1", "Alpha")
        val b = chapter(2, "2", "Alpha")
        val c = chapter(3, "3", "Alpha")
        val names = mapOf(a to "Alpha_Chapter 1", b to "Alpha_Same", c to "alpha_same")
        NotOnSourcePlan.withoutCollisions(names, emptySet()) shouldBe setOf(a)
        NotOnSourcePlan.withoutCollisions(names, setOf("ALPHA_chapter 1")).isEmpty() shouldBe true
    }

    @Test
    fun `a kept chapter takes the order of its nearest listed chapter`() {
        // Listed newest first: 5, 4, 3, 1
        val listed = listOf(
            chapter(-1, "5", order = 0),
            chapter(-1, "4", order = 1),
            chapter(-1, "3", order = 2),
            chapter(-1, "1", order = 3),
        )
        NotOnSourcePlan.keptOrder(chapter(1, "3.4", order = 9), listed) shouldBe 2
        NotOnSourcePlan.keptOrder(chapter(1, "2", order = 9), listed) shouldBe 2
        NotOnSourcePlan.keptOrder(chapter(1, "6", order = 9), listed) shouldBe 0
        NotOnSourcePlan.keptOrder(chapter(1, null, order = 9), listed) shouldBe null
        NotOnSourcePlan.keptOrder(chapter(1, "3", order = 9), listOf(chapter(-1, null))) shouldBe null
    }

    @Test
    fun `a kept chapter prefers neighbours in its own volume`() {
        val listed = listOf(
            chapter(-1, "1", volume = "2", order = 0),
            chapter(-1, "2", volume = "1", order = 1),
            chapter(-1, "1", volume = "1", order = 2),
        )
        NotOnSourcePlan.keptOrder(chapter(1, "1.5", volume = "2", order = 9), listed) shouldBe 0
        NotOnSourcePlan.keptOrder(chapter(1, "1.6", volume = "1", order = 9), listed) shouldBe 1
    }

    @Test
    fun `an unnumbered kept chapter stays under the one above it, or right above the one below`() {
        // Old order to new order: two new chapters came on top
        val orders = listOf(0L to 2L, 1L to 3L, 3L to 4L)
        NotOnSourcePlan.anchoredOrder(2, orders) shouldBe 3
        NotOnSourcePlan.anchoredOrder(1, orders) shouldBe 3
        NotOnSourcePlan.anchoredOrder(-1, orders) shouldBe 1
        NotOnSourcePlan.anchoredOrder(-1, listOf(0L to 0L)) shouldBe -1
        NotOnSourcePlan.anchoredOrder(5, emptyList()) shouldBe null
    }

    @Test
    fun `state is carried only forward, and progress only between unread chapters`() {
        val unread = Chapter.create().copy(id = 7, lastPageRead = 4)
        fun page(onto: Chapter, read: Boolean, page: Int) =
            NotOnSourcePlan.carried(onto, read, bookmark = false, page)?.let { it.read to it.lastPageRead }
        page(unread, read = false, page = 9) shouldBe (null to 9)
        page(unread, read = false, page = 3) shouldBe null
        page(unread, read = true, page = 9) shouldBe (true to null)
        page(unread.copy(read = true), read = false, page = 9) shouldBe null
        NotOnSourcePlan.carried(unread.copy(bookmark = true), read = false, bookmark = true, page = 0) shouldBe null
    }
}
