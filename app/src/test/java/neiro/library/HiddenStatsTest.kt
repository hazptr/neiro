package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HiddenStatsTest {

    @Test
    fun `hidden series' amounts come off the total`() {
        HiddenStats.without(100, listOf(1L to 30L, 2L to 20L, 3L to 5L), setOf(1L, 3L)) shouldBe 65
    }

    @Test
    fun `the total never goes below zero`() {
        HiddenStats.without(10, listOf(1L to 30L), setOf(1L)) shouldBe 0
    }
}
