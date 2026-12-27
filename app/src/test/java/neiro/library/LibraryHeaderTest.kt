package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LibraryHeaderTest {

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
