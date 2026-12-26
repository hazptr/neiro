package neiro.covers

import coil3.decode.DataSource
import coil3.request.SuccessResult
import coil3.transition.CrossfadeTransition
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test

class DownloadedFadeTest {

    private fun fades(from: DataSource, durationMillis: Int = 300): Boolean {
        val result = mockk<SuccessResult> { every { dataSource } returns from }
        return DownloadedFade(durationMillis).create(mockk(relaxed = true), result) is CrossfadeTransition
    }

    @Test
    fun `only what was downloaded fades in`() {
        DataSource.entries.associateWith { fades(it) } shouldBe mapOf(
            DataSource.MEMORY_CACHE to false,
            DataSource.MEMORY to true,
            DataSource.DISK to false,
            DataSource.NETWORK to true,
        )
    }

    @Test
    fun `nothing does with animations off`() {
        fades(DataSource.NETWORK, durationMillis = 0) shouldBe false
    }
}
