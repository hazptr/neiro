package neiro.track

import eu.kanade.tachiyomi.data.track.model.TrackSearch
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker

class SameSeriesTest {

    private val known = mapOf(MangaTracker.AniList to "7")

    private fun entry(id: Long, aniList: Int?, type: String = "manga") = MangaBakaCatalog.Entry(
        id = id,
        type = type,
        source = mapOf("anilist" to aniList?.let { MangaBakaCatalog.SourceId(JsonPrimitive(it)) }),
    )

    private fun find(vararg found: MangaBakaCatalog.Entry) = SameSeries.byId(known, found.toList())?.id

    @Test
    fun `the only entry that was found is it, of several none`() {
        find(entry(1, aniList = 7)) shouldBe 1
        find(entry(1, aniList = null)) shouldBe 1
        find(entry(1, aniList = 7), entry(2, aniList = 7)) shouldBe null
        find() shouldBe null
    }

    @Test
    fun `an entry with another id than the series has is another series`() {
        find(entry(1, aniList = 8)) shouldBe null
    }

    @Test
    fun `novels and the like are out`() {
        find(entry(1, aniList = 7, type = "manhwa")) shouldBe 1
        find(entry(1, aniList = 7, type = "novel")) shouldBe null
        find(entry(1, aniList = 7, type = "other")) shouldBe null
    }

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

    @Test
    fun `it is sure with a name and an author, and only of one`() {
        val it = found("Harbour", "Aoi Mori")
        SameSeries.byName(manga, listOf(found("Harbour", "Rin Abe"), it)) shouldBe it
        SameSeries.byName(manga, listOf(it, found("Minato", "Aoi Mori"))) shouldBe null
        SameSeries.byName(manga, listOf(found("Harbour"))) shouldBe null
        SameSeries.byName(manga, listOf(found("Other days", "Aoi Mori"))) shouldBe null
        SameSeries.byName(manga, listOf(found("Harbour", "Aoi Mori", "Novel"))) shouldBe null
        SameSeries.byName(manga.copy(author = null), listOf(it)) shouldBe null
    }
}
