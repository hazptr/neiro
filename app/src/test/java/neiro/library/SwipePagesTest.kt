package neiro.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.jupiter.api.Test

class SwipePagesTest {

    private val first = ViewPage(0, LazyGridState(), LazyListState())
    private val pages = SwipePages(first)

    // Never runs: finish() ends each move
    private val scope = CoroutineScope(StandardTestDispatcher() + Job())

    @Test
    fun `the incoming page is beside the shown one, within the width`() {
        pages.start(5L, side = 1, width = 100, stripStays = true, pillsStay = true)
        val incoming = pages.incoming!!
        pages.drag(-30f)
        pages.shift(first) shouldBe -30f
        pages.shift(incoming) shouldBe 70f
        pages.drag(20f)
        pages.shift(first) shouldBe 0f
        pages.drag(-140f)
        pages.shift(incoming) shouldBe 0f
    }

    @Test
    fun `a new touch lands a settling page at once, its view picked first`() {
        pages.start(5L, side = -1, width = 100, stripStays = true, pillsStay = true)
        val incoming = pages.incoming!!
        pages.drag(60f)
        var picked: Long? = null
        pages.settle(scope, 0f) {
            picked = it
            (pages.page === first) shouldBe true
        }
        pages.finish()
        picked shouldBe 5L
        (pages.page === incoming) shouldBe true
        pages.incoming shouldBe null
        pages.shift(incoming) shouldBe 0f
    }

    @Test
    fun `a swipe let go too early keeps the page`() {
        pages.start(5L, side = 1, width = 100, stripStays = true, pillsStay = true)
        pages.drag(-10f)
        pages.settle(scope, 0f, onLand = null)
        pages.finish()
        (pages.page === first) shouldBe true
        pages.incoming shouldBe null
    }

    @Test
    fun `the incoming page's strip leads from halfway`() {
        pages.leads(first) shouldBe true
        pages.start(5L, side = 1, width = 100, stripStays = true, pillsStay = false)
        val incoming = pages.incoming!!
        pages.drag(-40f)
        pages.leads(first) shouldBe true
        pages.leads(incoming) shouldBe false
        pages.drag(-60f)
        pages.leads(first) shouldBe false
        pages.leads(incoming) shouldBe true
    }
}
