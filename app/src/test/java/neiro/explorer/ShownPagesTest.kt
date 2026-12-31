package neiro.explorer

import androidx.compose.ui.graphics.ImageBitmap
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.mockk
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds

/** The pictures of pages in the sheet that asks about unclear files: only of what is seen, and only while it is. */
class ShownPagesTest {

    private class Pages : ShownPages.Reader {
        val asked = ArrayList<Int>()
        var opened = 0
        val image = mockk<ImageBitmap>()

        override suspend fun open(): Int {
            opened++
            return 9
        }

        override suspend fun page(at: Int): ImageBitmap {
            asked += at + 1
            return image
        }
    }

    @Test
    fun `a row that scrolls by isn't asked for`() = runTest {
        val reader = Pages()
        val pages = ShownPages(reader, rest = 300.milliseconds)
        val passing = launch { pages.follow(MutableStateFlow(2)) }
        advanceTimeBy(200.milliseconds)
        passing.cancelAndJoin()
        reader.opened shouldBe 0
        val staying = launch { pages.follow(MutableStateFlow(2)) }
        advanceTimeBy(301.milliseconds)
        reader.asked shouldBe listOf(2)
        staying.cancelAndJoin()
    }

    @Test
    fun `the picture goes with its row, and comes back`() = runTest {
        val reader = Pages()
        val pages = ShownPages(reader)
        repeat(2) {
            val row = launch { pages.follow(MutableStateFlow(2)) }
            runCurrent()
            (pages.picture as ShownPages.Picture.Shown).image shouldBeSameInstanceAs reader.image
            row.cancelAndJoin()
            pages.picture shouldBe ShownPages.Picture.None
        }
        reader.opened shouldBe 1
        reader.asked shouldBe listOf(2, 2)
    }

    @Test
    fun `it keeps the last three pages`() = runTest {
        val reader = Pages()
        val pages = ShownPages(reader)
        val page = MutableStateFlow(1)
        val row = launch { pages.follow(page) }
        listOf(1, 2, 3, 4, 3, 2, 1).forEach {
            page.value = it
            runCurrent()
        }
        reader.asked shouldBe listOf(1, 2, 3, 4, 1)
        row.cancelAndJoin()
    }
}
