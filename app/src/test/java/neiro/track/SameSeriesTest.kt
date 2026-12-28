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

    @Test
    fun `by its name a series is every comic called that, in any language, but no novel and no double`() {
        fun called(id: Long, vararg names: String, type: String = "manga", mergedWith: Long? = null) =
            MangaBakaCatalog.Entry(
                id = id,
                type = type,
                title = names.first(),
                secondaryTitles = mapOf("en" to names.drop(1).map { MangaBakaCatalog.Title(it) }, "ja" to null),
                mergedWith = mergedWith,
            )

        val found = listOf(
            called(1, "Minato", "harbour!"),
            called(2, "Harbour lights"),
            called(3, "Harbour", type = "novel"),
            called(4, "Harbour", mergedWith = 1),
            called(5, "Harbour", type = "manhwa"),
        )
        SameSeries.named("Harbour", found).map { it.id } shouldBe listOf(1L, 5L)
        SameSeries.named("Pier", found) shouldBe emptyList()
        SameSeries.named(" ", found) shouldBe emptyList()
    }

    @Test
    fun `ids written another way don't speak against each other`() {
        fun fits(tracker: MangaTracker, theirs: String, id: String) = SameSeries.byId(
            mapOf(tracker to id),
            listOf(
                MangaBakaCatalog.Entry(
                    id = 1,
                    type = "manga",
                    source = mapOf(
                        (if (tracker == MangaTracker.Kitsu) "kitsu" else "manga_updates") to
                            MangaBakaCatalog.SourceId(JsonPrimitive(theirs)),
                    ),
                ),
            ),
        ) != null
        fits(MangaTracker.Kitsu, "12", "13") shouldBe false
        fits(MangaTracker.Kitsu, "12", "harbour") shouldBe true
        val new = "pb8uwds".toLong(36)
        fits(MangaTracker.MangaUpdates, "pb8uwds", "$new") shouldBe true
        fits(MangaTracker.MangaUpdates, "pb8uwds", "${new + 1}") shouldBe false
        // From before its links had them in base 36
        fits(MangaTracker.MangaUpdates, "pb8uwds", "1234") shouldBe true
    }
}
