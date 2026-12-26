package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.category.model.Category

class ViewMenuHostTest {

    private val romance = Category(id = 1, name = "Romance", order = 1, flags = 0)
    private val shoujo = Category(id = 2, name = "Shoujo", order = 2, flags = 0)

    @Test
    fun `a view's menu leaves that of All among its subviews shut`() {
        val host = ViewMenuHost()
        host.open(romance, ViewMenuPlace.Views)
        host.isOpen(romance, ViewMenuPlace.Views) shouldBe true
        host.isOpen(romance, ViewMenuPlace.Subviews) shouldBe false
    }

    @Test
    fun `opening another menu shuts the one open`() {
        val host = ViewMenuHost()
        host.open(romance, ViewMenuPlace.Subviews)
        host.open(shoujo, ViewMenuPlace.Subviews)
        host.isOpen(romance, ViewMenuPlace.Subviews) shouldBe false
        host.isOpen(shoujo, ViewMenuPlace.Subviews) shouldBe true
    }

    @Test
    fun `close shuts every place`() {
        val host = ViewMenuHost()
        host.open(romance, ViewMenuPlace.Views)
        host.close()
        host.isOpen(romance, ViewMenuPlace.Views) shouldBe false
        host.menuFor shouldBe null
    }
}
