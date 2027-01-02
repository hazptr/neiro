package neiro.chapters

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class NumberOrderTest {

    /** Sorts chapters written as "volume:number", either left out when there is none. */
    private fun sorted(vararg chapters: String): List<String> {
        val all = chapters.map { text ->
            val (volume, number) = text.split(":").map { if (it.isEmpty()) null else MangaOrdinal.parse(it) }
            Chapter.create().copy(name = text, volume = volume, number = number)
        }
        return all.sortedWith(NumberOrder.of(all)).map { it.name }
    }

    @Test
    fun `volumes come first only when every chapter with a number has one`() {
        sorted("2:1", "1:2", "1:1", "2:2") shouldBe listOf("1:1", "1:2", "2:1", "2:2")
        sorted("2:7", ":6", "1:5") shouldBe listOf("1:5", ":6", "2:7")
        sorted(":10", ":9", ":1") shouldBe listOf(":1", ":9", ":10")
    }

    @Test
    fun `one without a number says nothing of the others`() {
        sorted(":", "2:1", ":-2", "1:2") shouldBe listOf("1:2", "2:1", ":", ":-2")
        sorted("2:", "1:") shouldBe listOf("1:", "2:")
    }
}
