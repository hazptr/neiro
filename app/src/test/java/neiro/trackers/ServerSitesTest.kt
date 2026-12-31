package neiro.trackers

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus

/** The answers are those of a server with a file of ours, cut down: Komga of October 2026, Kavita 0.9.2. */
class ServerSitesTest {
    private val sites = AnsweringSites()

    private fun komga(meta: String) = """{"id":"A1","name":"Little Nemo","metadata":{"title":"Little Nemo",
        "publisher":"New York Herald","genres":["fantasy","adventure"],$meta},
        "booksMetadata":{"authors":[{"name":"A. Translator","role":"translator"},
          {"name":"Winsor McCay","role":"penciller"},{"name":"Winsor McCay","role":"writer"}],
          "tags":["dreams"],"releaseDate":"1905-10-15","summary":"A boy travels every night."}}"""

    private val nemo = Details(
        title = "Little Nemo",
        authors = listOf("Winsor McCay"),
        artists = listOf("Winsor McCay"),
        description = "A boy travels every night.",
        tags = listOf("fantasy", "adventure", "dreams"),
        cover = "http://home:25600/api/v1/series/A1/thumbnail",
        year = 1905,
        facts = listOf(Fact(Fact.Kind.PUBLISHER, "New York Herald")),
    )

    @Test
    fun `Komga where it is now, with what its files say`() = runBlocking<Unit> {
        val server = KomgaDetails("http://home:25600", sites.http)
        val at = at(0, "http://before:25600/api/v1/series/A1")
        sites["/api/v1/series/A1"] = komga(
            """"status":"ONGOING","statusLock":false,"summary":"","ageRating":null,"tags":[],"links":[],
            "alternateTitles":[]""",
        )
        server.details(at) shouldBe nemo
        sites["/api/v1/series/A1"] = komga(
            """"status":"ENDED","statusLock":false,"summary":"Dreams.","ageRating":13,"tags":["dreams"],
            "links":[{"label":"Wikipedia","url":"https://en.wikipedia.org/wiki/Little_Nemo"}],
            "alternateTitles":[{"label":"French","title":"Le petit Nemo"}]""",
        )
        server.details(at) shouldBe nemo.copy(
            names = listOf(Name("Le petit Nemo")),
            description = "Dreams.",
            status = MangaStatus.Completed,
            contentRating = ContentRating.Teen,
            links = listOf(ExternalLink("Wikipedia", "https://en.wikipedia.org/wiki/Little_Nemo")),
        )
        sites["/api/v1/series/A1"] = komga(""""status":"ONGOING","statusLock":true""")
        server.details(at)?.status shouldBe MangaStatus.Ongoing
        server.details(at(0, "http://home:25600/api/v1/series/A2")) shouldBe null
    }

    @Test
    fun `a reading list on Komga`() = runBlocking<Unit> {
        sites["/api/v1/readlists/B1"] = """{"id":"B1","name":"Evening","summary":"To read","bookIds":["C1"]}"""
        KomgaDetails("http://home", sites.http).details(at(0, "http://home/api/v1/readlists/B1")) shouldBe Details(
            title = "Evening",
            description = "To read",
            cover = "http://home/api/v1/readlists/B1/thumbnail",
        )
    }

    @Test
    fun `Kavita, in two answers`() = runBlocking<Unit> {
        val server = KavitaDetails(sites.http)
        val at = at(0, "http://home:5000/api/Series/1")
        sites["/api/Series/1"] = """{"id":1,"name":"Little Nemo","localizedName":"Le petit Nemo"}"""
        sites["/api/Series/metadata"] = """{"summary":"A boy travels every night.",
            "genres":[{"id":2,"title":"Adventure"}],"tags":[{"id":1,"title":"Dreams"}],
            "writers":[{"id":1,"name":"Winsor McCay"}],"pencillers":[{"id":1,"name":"Winsor McCay"}],
            "publishers":[{"id":3,"name":"New York Herald"}],"ageRating":8,"releaseYear":1905,"totalCount":2,
            "publicationStatus":0,"publicationStatusLocked":false,"webLinks":"https://a/1,https://a/2"}"""
        server.details(at) shouldBe Details(
            title = "Little Nemo",
            names = listOf(Name("Le petit Nemo")),
            authors = listOf("Winsor McCay"),
            artists = listOf("Winsor McCay"),
            description = "A boy travels every night.",
            tags = listOf("Adventure", "Dreams"),
            status = MangaStatus.Ongoing,
            contentRating = ContentRating.Teen,
            year = 1905,
            links = listOf(ExternalLink("https://a/1", "https://a/1"), ExternalLink("https://a/2", "https://a/2")),
            facts = listOf(Fact(Fact.Kind.PUBLISHER, "New York Herald")),
        )
        sites.asked.last().url.queryParameter("seriesId") shouldBe "1"
    }

    @Test
    fun `Kavita says nothing of a file without any, and has an empty answer for a series that is gone`() =
        runBlocking<Unit> {
            val server = KavitaDetails(sites.http)
            val at = at(0, "http://home:5000/api/Series/2")
            sites["/api/Series/2"] = """{"id":2,"name":"Bare","localizedName":""}"""
            sites["/api/Series/metadata"] = """{"summary":"","genres":[],"tags":[],"writers":[],"ageRating":0,
                "releaseYear":0,"totalCount":0,"publicationStatus":0,"publicationStatusLocked":false,"webLinks":""}"""
            server.details(at) shouldBe Details(title = "Bare")
            sites.set("/api/Series/metadata", 204, "")
            server.details(at) shouldBe null
        }
}
