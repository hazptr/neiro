package neiro.track

import eu.kanade.tachiyomi.data.track.model.TrackSearch
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class SearchOrderTest {

    private val manga = Manga.create().copy(title = "Harbour", altTitles = listOf("Minato"), author = "Mori Aoi")

    private fun found(title: String, author: String? = null, type: String = "Manga") = TrackSearch.create(2).apply {
        this.title = title
        authors = listOfNotNull(author)
        publishing_type = type
    }

    @Test
    fun `what has a name of the series comes first, then what its author made, novels last`() {
        val novel = found("Harbour", "Aoi Mori", "Light novel")
        val other = found("Harbour lights")
        val same = found("Other days", "Aoi Mori")
        val named = found("minato")
        val it = found("Harbour", "Aoi Mori")
        SameSeries.ordered(manga, listOf(novel, other, same, named, it)) shouldBe listOf(it, named, same, other, novel)
    }
}
