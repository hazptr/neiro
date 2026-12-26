package neiro.story

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR

class CopiedTest {

    private val manga = Manga.create().copy(title = "Port of Glass")

    @Test
    fun `only what the series has`() {
        copied(manga).map { it.first to it.third } shouldBe listOf(MR.strings.title to "Port of Glass")
        copied(manga.copy(author = " ", description = "\n")).map { it.first } shouldBe listOf(MR.strings.title)
    }

    @Test
    fun `everything in order, the description as the page shows it`() {
        val full = manga.copy(
            altTitles = listOf("Glashafen", "Puerto de cristal"),
            author = " Nila Harrow ",
            description = "A **harbour** town.\n\nA storm.",
        )
        copied(full).map { it.first to it.third } shouldBe listOf(
            MR.strings.title to "Port of Glass",
            MR.strings.neiro_copy_names to "Glashafen\nPuerto de cristal",
            MR.strings.author to "Nila Harrow",
            MR.strings.neiro_copy_description to "A harbour town.\nA storm.",
        )
    }
}
