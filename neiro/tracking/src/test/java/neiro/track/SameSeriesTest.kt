package neiro.track

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker

class SameSeriesTest {

    private val known = mapOf(MangaTracker.AniList to "7")

    private fun entry(id: Long, aniList: Int?, type: String = "manga") = CatalogEntry(
        id = id,
        type = type,
        source = mapOf("anilist" to aniList?.let { CatalogEntry.SourceId(JsonPrimitive(it)) }),
    )

    private fun find(vararg found: CatalogEntry) = SameSeries.byId(known, found.toList())?.id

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

    @Test
    fun `by its name a series is every comic called that, in any language, but no novel and no double`() {
        fun called(id: Long, vararg names: String, type: String = "manga", mergedWith: Long? = null) = CatalogEntry(
            id = id,
            type = type,
            title = names.first(),
            secondaryTitles = mapOf("en" to names.drop(1).map { CatalogEntry.Title(it) }, "ja" to null),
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

    /** A series here, and the entry with its name. */
    private fun judged(
        title: String = "Harbour",
        here: Int? = 40,
        genres: List<String> = emptyList(),
        people: List<String> = listOf("Aki Ito"),
        vararg found: CatalogEntry,
    ) = SameSeries.judged(SameSeries.Facts(listOf(title), people, genres, known, here), found.toList())

    private fun theirs(
        title: String = "Harbour",
        by: List<String> = listOf("ITOU Aki"),
        chapters: Int? = 40,
        genres: List<String> = emptyList(),
        aniList: Int? = null,
        id: Long = 1,
    ) = entry(id, aniList).copy(
        title = title,
        authors = by,
        genres = genres,
        totalChapters = chapters?.let(::JsonPrimitive),
    )

    @Test
    fun `what speaks against a match of the same name`() {
        fun doubt(one: List<Match>) = one.single().doubt
        doubt(judged(found = arrayOf(theirs()))) shouldBe null
        doubt(judged(found = arrayOf(theirs(aniList = 8)))) shouldBe Doubt.LINKED
        doubt(judged(title = "Harbour (Official Colored)", found = arrayOf(theirs()))) shouldBe Doubt.COLOR
        doubt(judged(found = arrayOf(theirs(genres = listOf("One Shot"))))) shouldBe Doubt.ONE_SHOT
        doubt(judged(genres = listOf("Oneshot"), found = arrayOf(theirs(genres = listOf("One Shot"))))) shouldBe null
        doubt(judged(title = "Harbour: Season 2", found = arrayOf(theirs()))) shouldBe Doubt.SEASON
        doubt(judged(found = arrayOf(theirs(by = listOf("Mori Ren"))))) shouldBe Doubt.AUTHOR
        doubt(judged(found = arrayOf(theirs(by = emptyList())))) shouldBe null
        // Half the chapters may be behind; a few of many are another series, as are many of a few
        mapOf(20 to null, 9 to Doubt.CHAPTERS, 63 to null, 64 to Doubt.CHAPTERS, null to null).forEach { (here, why) ->
            withClue(here) { doubt(judged(here = here, found = arrayOf(theirs()))) shouldBe why }
        }
    }

    @Test
    fun `a season or part that only one of them says speaks against it, however it is written`() {
        val later = listOf(
            "Harbour Season 2",
            "Harbour S2",
            "Harbour 2nd Season",
            "Harbour Second Season",
            "Harbour: Season Two",
            "Harbour II",
            "Harbour II: Home",
            "Harbour Part II",
        )
        fun doubt(here: String, there: String) = judged(title = here, found = arrayOf(theirs(there))).single().doubt
        later.forEach {
            withClue(it) {
                doubt(it, "Harbour") shouldBe Doubt.SEASON
                doubt("Harbour", it) shouldBe Doubt.SEASON
                doubt(it, "Harbour Part 2") shouldBe null
                doubt(it, "Harbour III") shouldBe Doubt.SEASON
            }
        }
        // Words that only look like one
        listOf(
            "Harbour No. 8",
            "The Book I Wrote",
            "My Second Life",
            "One Part",
            "Harbour x II Lights",
            "Two Blue Harbours",
        ).forEach {
            withClue(it) { doubt(it, "Harbour") shouldBe null }
        }
    }

    @Test
    fun `of several with its name only the one by its author is offered, and none where another may be theirs`() {
        fun offered(vararg found: CatalogEntry) =
            SameSeries.theOne(judged(found = found))?.ids?.get(MangaTracker.MangaBaka)
        val other = theirs(by = listOf("Mori Ren"), id = 2)
        offered(theirs(), other) shouldBe "1"
        offered(theirs(), theirs(by = emptyList(), id = 2)) shouldBe null
        offered(theirs(), theirs(id = 2)) shouldBe null
        offered(theirs(chapters = null), other) shouldBe null
        // The only one is offered whatever speaks against it
        offered(other) shouldBe "2"
    }

    @Test
    fun `ids written another way don't speak against each other`() {
        fun fits(tracker: MangaTracker, theirs: String, id: String) = SameSeries.byId(
            mapOf(tracker to id),
            listOf(
                CatalogEntry(
                    id = 1,
                    type = "manga",
                    source = mapOf(
                        (if (tracker == MangaTracker.Kitsu) "kitsu" else "manga_updates") to
                            CatalogEntry.SourceId(JsonPrimitive(theirs)),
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
