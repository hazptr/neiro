package neiro.track

import io.kotest.matchers.shouldBe
import neiro.track.MangaBakaCatalog.Entry
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker

class SameSeriesTest {

    private fun entry(
        id: Long,
        vararg names: String,
        by: List<String>? = listOf(
            "Aoi Mori",
        ),
        type: String = "manga",
        aniList: Int? = null,
    ) =
        Entry(
            id = id,
            type = type,
            titles = names.map(MangaBakaCatalog::Title),
            authors = by,
            source = mapOf(
                "anilist" to aniList?.let {
                    MangaBakaCatalog.SourceId(kotlinx.serialization.json.JsonPrimitive(it))
                },
            ),
        )

    private fun find(
        title: String,
        vararg found: Entry,
        others: List<String> = emptyList(),
        author: String? = "Aoi Mori",
        known: Map<MangaTracker, String> = emptyMap(),
    ) = SameSeries.byName(
        Manga.create().copy(title = title, altTitles = others, author = author),
        known,
        found.toList(),
    )?.id

    @Test
    fun `an entry with the same name is it, however it's written`() {
        find(
            "The Quiet Harbour (Official)",
            entry(1, "Shizuka na Minato", "The quiet harbour!"),
            entry(2, "Quiet Harbour"),
        ) shouldBe
            1
        find("Tiché přístaviště", entry(1, "Tiche pristaviste")) shouldBe 1
        find("静かな港", entry(1, "静かな港"), entry(2, "静かな港 2")) shouldBe 1
    }

    @Test
    fun `one of the series' other names is as good`() {
        find("Le port", entry(1, "Quiet Harbour"), others = listOf("Quiet Harbour")) shouldBe 1
    }

    @Test
    fun `a name that is only close is nothing`() {
        find(
            "Quiet Harbour",
            entry(1, "Quiet Harbour 2"),
            entry(2, "Quiet Harbor"),
            entry(3, "The Quiet Harbour"),
        ) shouldBe
            null
    }

    @Test
    fun `between several the author settles it, or nothing does`() {
        val two = arrayOf(entry(1, "Harbour", by = listOf("Mori Aoi")), entry(2, "Harbour", by = listOf("Jan Novak")))
        find("Harbour", *two) shouldBe 1
        find("Harbour", *two, author = "Someone Else") shouldBe null
        find("Harbour", *two, entry(3, "Harbour", by = listOf("Aoi MORI"))) shouldBe null
    }

    @Test
    fun `an author has to fit`() {
        val one = entry(1, "Harbour", by = listOf("OOTA Shouko", "Kei Ito"))
        find("Harbour", one, author = "Shoko Ota") shouldBe 1
        find("Harbour", one, author = "Writer, Ito Kei") shouldBe 1
        find("Harbour", one, author = "Jan Novak") shouldBe null
        find("Harbour", one, author = null) shouldBe null
        find("Harbour", entry(1, "Harbour", by = null)) shouldBe null
    }

    @Test
    fun `novels and the like are out`() {
        find("Harbour", entry(1, "Harbour", type = "novel"), entry(2, "Harbour", type = "manhwa")) shouldBe 2
        find("Harbour", entry(1, "Harbour", type = "other")) shouldBe null
        SameSeries.byId(emptyMap(), listOf(entry(1, "Harbour", type = "novel"))) shouldBe null
    }

    @Test
    fun `an entry with another id than the series has is another series`() {
        val known = mapOf(MangaTracker.AniList to "7")
        find("Harbour", entry(1, "Harbour", aniList = 8), known = known) shouldBe null
        find("Harbour", entry(1, "Harbour"), known = known) shouldBe 1
        SameSeries.byId(known, listOf(entry(1, "Other", aniList = 7)))?.id shouldBe 1
        SameSeries.byId(known, listOf(entry(1, "Other", aniList = 7), entry(2, "Other", aniList = 7))) shouldBe null
    }
}
