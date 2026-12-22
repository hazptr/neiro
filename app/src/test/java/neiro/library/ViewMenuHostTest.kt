package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.category.model.Category

class ViewMenuHostTest {

    private val romance = Category(id = 1, name = "Romance", order = 1, flags = 0)
    private val shoujo = Category(id = 2, name = "Shoujo", order = 2, flags = 0)

    @Test
    fun `a view's tile menu leaves its All pill's menu shut`() {
        val host = ViewMenuHost()
        host.open(romance, ViewMenuPlace.Tile)
        host.isOpen(romance, ViewMenuPlace.Tile) shouldBe true
        host.isOpen(romance, ViewMenuPlace.Pill) shouldBe false
    }

    @Test
    fun `opening another menu shuts the one open`() {
        val host = ViewMenuHost()
        host.open(romance, ViewMenuPlace.Pill)
        host.open(shoujo, ViewMenuPlace.Pill)
        host.isOpen(romance, ViewMenuPlace.Pill) shouldBe false
        host.isOpen(shoujo, ViewMenuPlace.Pill) shouldBe true
    }

    @Test
    fun `close shuts every place`() {
        val host = ViewMenuHost()
        host.open(romance, ViewMenuPlace.Tile)
        host.close()
        host.isOpen(romance, ViewMenuPlace.Tile) shouldBe false
        host.menuFor shouldBe null
    }
}
