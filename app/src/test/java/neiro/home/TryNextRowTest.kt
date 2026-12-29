package neiro.home

import androidx.compose.foundation.lazy.LazyListState
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TryNextRowTest {

    @Test
    fun `it stays at its start, and where it was scrolled to before it is laid out again`() {
        for ((index, offset) in listOf(0 to 0, 5 to 20, 0 to 20)) {
            val state = LazyListState(index, offset)
            state.staysAtStart()
            state.firstVisibleItemIndex shouldBe index
            state.firstVisibleItemScrollOffset shouldBe offset
        }
    }
}
