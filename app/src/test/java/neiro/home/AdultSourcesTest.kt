package neiro.home

import eu.kanade.tachiyomi.extension.model.Extension
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import mihon.domain.extension.model.ContentWarning
import org.junit.jupiter.api.Test

class AdultSourcesTest {

    private fun loaded(warning: ContentWarning, vararg ids: Long) = mockk<Extension.Loaded> {
        every { contentWarning } returns warning
        every { sources } returns ids.map { id -> mockk { every { this@mockk.id } returns id } }
    }

    private fun available(warning: ContentWarning, vararg ids: Long) = mockk<Extension.Available> {
        every { contentWarning } returns warning
        every { sources } returns ids.map { id -> mockk { every { this@mockk.id } returns id } }
    }

    @Test
    fun `sources of extensions marked 18+, installed or only listed`() {
        AdultSources.update(
            known = emptySet(),
            loaded = listOf(loaded(ContentWarning.NSFW, 1, 2), loaded(ContentWarning.SAFE, 3)),
            available = listOf(available(ContentWarning.NSFW, 4), available(ContentWarning.SAFE, 5)),
        ) shouldBe setOf(1L, 2L, 4L)
    }

    @Test
    fun `a removed extension's sources stay known, a corrected one's don't`() {
        AdultSources.update(setOf(1, 2), listOf(loaded(ContentWarning.SAFE, 2)), emptyList()) shouldBe setOf(1L)
    }

    @Test
    fun `the installed extension decides over the listed one`() {
        AdultSources.update(
            known = emptySet(),
            loaded = listOf(loaded(ContentWarning.NSFW, 1)),
            available = listOf(available(ContentWarning.SAFE, 1)),
        ) shouldBe setOf(1L)
    }
}
