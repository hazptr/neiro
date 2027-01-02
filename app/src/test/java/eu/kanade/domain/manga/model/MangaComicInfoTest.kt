package eu.kanade.domain.manga.model

import io.kotest.matchers.shouldBe
import neiro.details.Edit
import neiro.details.SeriesEdits
import neiro.details.edited
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

class MangaComicInfoTest {

    @Test
    fun `a downloaded chapter names the series as the user does`() {
        val manga = Manga.create().copy(title = "Harbour", author = "Somebody", favoriteAt = Instant.DISTANT_PAST)
        val edited = manga.edited(SeriesEdits(title = Edit("The Harbour"), author = Edit("A. Keeper")))

        val info = edited.getComicInfo(emptyList(), null, "Northwind")

        info.series?.value shouldBe "The Harbour"
        info.writer?.value shouldBe "A. Keeper"
    }
}
