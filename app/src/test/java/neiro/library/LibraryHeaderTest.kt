package neiro.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LibraryHeaderTest {

    private val header = HeaderScroll().apply { height = 100 }

    private fun scroll(by: Float) =
        header.connection.onPostScroll(Offset(0f, by), Offset.Zero, NestedScrollSource.UserInput)

    @Test
    fun `it goes with the list and comes back as that turns`() {
        scroll(-60f)
        header.offset(scrolled = 60) shouldBe -60f
        scroll(-400f)
        header.offset(scrolled = 460) shouldBe -100f
        scroll(30f)
        header.offset(scrolled = 430) shouldBe -70f
    }

    @Test
    fun `at the top of the list it is always there`() {
        scroll(-400f)
        // Another view starts at its top, with no scrolling
        header.offset(scrolled = 0) shouldBe 0f
        header.offset(scrolled = 20) shouldBe -20f
    }

    @Test
    fun `it stays while the list is searched`() {
        header.isFixed = true
        scroll(-400f)
        header.offset(scrolled = 400) shouldBe 0f
    }

    @Test
    fun `the words' mark goes with a swipe and is there when it lands`() {
        val mark = ViewMark(1)
        mark.place(next = -1, part = 0f) shouldBe 1f
        mark.place(next = 3, part = 0.5f) shouldBe 2f
        mark.land(3)
        mark.place(next = -1, part = 0f) shouldBe 3f
        // A view that isn't in this row
        mark.land(-1)
        mark.place(next = -1, part = 0f) shouldBe 3f
    }
}
