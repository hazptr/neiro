package neiro.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TryNextRowTest {

    @Test
    fun `it stays at its start, and where it was scrolled to before it is laid out again`() {
        for ((index, offset) in listOf(0 to 0, 5 to 20, 0 to 20)) {
            val state = LazyListState(index, offset)
            state.staysAtStart() shouldBe (index == 0 && offset == 0)
            state.firstVisibleItemIndex shouldBe index
            state.firstVisibleItemScrollOffset shouldBe offset

            val grid = LazyGridState(index, offset)
            grid.staysAtStart() shouldBe (index == 0 && offset == 0)
            grid.firstVisibleItemIndex shouldBe index
            grid.firstVisibleItemScrollOffset shouldBe offset
        }
    }
}
