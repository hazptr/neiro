package neiro.details

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.time.Instant

class SeriesEditsTest {

    private val given = SeriesDetails(
        title = "Lantern Road",
        author = "A. Writer",
        artist = "B. Painter",
        description = "A road.",
        status = MangaStatus.Ongoing,
        genre = listOf("Drama", "Slow"),
        banner = "https://a.example/banner.jpg",
        altTitles = listOf("Lamp Street"),
        externalLinks = listOf(ExternalLink("Shop", "https://a.example/shop")),
        extraInfo = listOf(ExtraInfo("Year", "2019")),
        originalLanguage = "ja",
        language = "en",
        contentRating = ContentRating.Teen,
        rating = MangaRating(70, 12),
        stats = MangaStats(views = 100, likes = 10, followers = 1),
    )

    private val tracker = Origin.tracker(2)

    private val every = SeriesEdits(
        title = Edit("Lamp Road", tracker),
        author = Edit("C. Writer"),
        artist = Edit(""),
        description = Edit("Another road."),
        status = Edit(MangaStatus.Completed),
        genre = ListEdit(own = listOf(Edit("Quiet", tracker)), out = setOf("slow")),
        banner = Edit(""),
        altTitles = ListEdit(own = listOf(Edit("Road of Lamps"))),
        links = ListEdit(own = listOf(Edit(ExternalLink("Site", "https://b.example", "en")))),
        info = ListEdit(onlyMine = true),
        originalLanguage = Edit("ko"),
        language = Edit("fr"),
        contentRating = Edit(null),
        score = Edit(85, tracker),
        votes = Edit(null),
        views = Edit(5),
        likes = Edit(null),
        followers = Edit(7),
    )

    @Test
    fun `an edited field shows the user's value, a blank one nothing`() {
        every.on(given) shouldBe SeriesDetails(
            title = "Lamp Road",
            author = "C. Writer",
            artist = null,
            description = "Another road.",
            status = MangaStatus.Completed,
            genre = listOf("Quiet", "Drama"),
            banner = null,
            altTitles = listOf("Road of Lamps", "Lamp Street", "Lantern Road"),
            externalLinks = listOf(
                ExternalLink("Site", "https://b.example", "en"),
                ExternalLink("Shop", "https://a.example/shop"),
            ),
            extraInfo = emptyList(),
            originalLanguage = "ko",
            language = "fr",
            contentRating = null,
            rating = MangaRating(85, null),
            stats = MangaStats(views = 5, likes = null, followers = 7),
        )
        SeriesEdits.NONE.on(given) shouldBe given
    }

    @Test
    fun `what is stored reads back the same, and only edited fields are in it`() {
        SeriesEdits.decoded(every.encoded()) shouldBe every
        SeriesEdits(title = Edit("Lamp Road")).encoded() shouldBe """{"title":{"value":"Lamp Road"}}"""
        SeriesEdits(contentRating = Edit(null)).encoded() shouldBe """{"contentRating":{"value":null}}"""
        // Codes: Mihon may rename its enums
        every.encoded() shouldNotContain "Completed"
    }

    @Test
    fun `what a later version stores is kept to what this one knows`() {
        val later = """{"title":{"value":"Lamp Road","from":"source:5:ab12","seen":3},"mood":{"value":"calm"}}"""
        SeriesEdits.decoded(later) shouldBe SeriesEdits(title = Edit("Lamp Road", Origin("source:5:ab12")))
    }

    @Test
    fun `the source's value is no edit`() {
        val same = SeriesEdits(
            title = Edit(" Lantern Road "),
            author = Edit("A. Writer", tracker),
            artist = Edit("B. Painter"),
            description = Edit("A road.\n"),
            status = Edit(MangaStatus.Ongoing),
            genre = ListEdit(own = listOf(Edit("Drama"))),
            banner = Edit("https://a.example/banner.jpg"),
            altTitles = ListEdit(own = listOf(Edit(" "))),
            links = ListEdit(own = listOf(Edit(ExternalLink("Shop", "")))),
            info = ListEdit(own = listOf(Edit(ExtraInfo("Year ", "2019")))),
            originalLanguage = Edit("ja"),
            language = Edit("en"),
            contentRating = Edit(ContentRating.Teen),
            score = Edit(70),
            votes = Edit(12),
            views = Edit(100),
            likes = Edit(10),
            followers = Edit(1),
        )
        same.against(given) shouldBe SeriesEdits.NONE
        every.against(given) shouldBe every
        SeriesEdits(author = Edit(" ")).against(given.copy(author = null)) shouldBe SeriesEdits.NONE
        SeriesEdits(score = Edit(120)).against(given) shouldBe SeriesEdits(score = Edit(100))
    }

    @Test
    fun `only the title can't be blank`() {
        SeriesEdits(title = Edit(" "), author = Edit(" ")).against(given) shouldBe SeriesEdits(author = Edit(""))
    }

    @Test
    fun `the other values go on under an edited one`() {
        val edits = SeriesEdits(author = Edit("C. Writer"), genre = ListEdit(out = setOf("slow")))
        val later = given.copy(author = "D. Writer", artist = "E. Painter", genre = listOf("Slow", "Drama", "New"))
        edits.on(later) shouldBe
            later.copy(author = "C. Writer", genre = listOf("Drama", "New"))
    }

    @Test
    fun `a score of the user's says something though nobody voted`() {
        val unrated = given.copy(rating = MangaRating(0, 0))
        SeriesEdits(score = Edit(80)).on(unrated).rating shouldBe MangaRating(80, null)
        SeriesEdits(score = Edit(80)).on(given.copy(rating = null)).rating shouldBe MangaRating(80, null)
        SeriesEdits(score = Edit(null)).on(given).rating shouldBe null
        SeriesEdits(votes = Edit(3)).on(given).rating shouldBe MangaRating(70, 3)
    }

    @Test
    fun `a field in a form this version can't read loses only itself, and is stored on`() {
        val later = """{"title":{"value":"Lamp Road","seen":3},"score":{"value":"8.5"},"mood":{"value":"calm"}}"""
        val stored = SeriesEdits.fields(later)
        SeriesEdits.decoded(later) shouldBe SeriesEdits(title = Edit("Lamp Road"))
        SeriesEdits.decoded(later).over(stored) shouldBe stored
        val typed = SeriesEdits(author = Edit("Me"), score = Edit(70)).over(stored)
        typed.toString() shouldBe """{"mood":{"value":"calm"},"author":{"value":"Me"},"score":{"value":70}}"""
    }

    @Test
    fun `a series shows its edits only in the library, and always gives back what its source said`() {
        val outside = Manga.create().copy(id = 1, title = "Lantern Road", author = "A. Writer")
        outside.edited(every) shouldBe outside
        val inside = outside.copy(favoriteAt = Instant.fromEpochSeconds(1))
        val shown = inside.edited(every)
        shown.title shouldBe "Lamp Road"
        shown.sourceTitle shouldBe "Lantern Road"
        shown.asGiven() shouldBe inside
        shown.edited(null) shouldBe inside
        // Once more isn't twice
        shown.edited(every) shouldBe shown
        inside.edited(SeriesEdits(author = Edit("A. Writer"))) shouldBe inside
        // Any other change to it stays
        shown.copy(notes = "Read this").asGiven() shouldBe inside.copy(notes = "Read this")
    }

    @Test
    fun `the link of a cover is an edit that shows in none of the details, kept only where it may be`() {
        val linked = SeriesEdits(cover = Edit("https://a.example/cover.jpg", tracker))
        linked.isEmpty shouldBe false
        linked.on(given) shouldBe given
        linked.against(given) shouldBe linked
        SeriesEdits.decoded(linked.encoded()) shouldBe linked
        SeriesEdits(cover = Edit("https://a.example/cover.jpg?token=1")).against(given) shouldBe SeriesEdits.NONE
    }
}
