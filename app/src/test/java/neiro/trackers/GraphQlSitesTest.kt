package neiro.trackers

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import neiro.network.Refused
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus
import java.io.IOException

/** The answers have the shape of the sites' real ones, cut down, about series in the public domain. */
class GraphQlSitesTest {
    private val sites = AnsweringSites()

    @Test
    fun `AniList, without spoilers and weak tags`() = runBlocking<Unit> {
        sites["/"] = """{"data":{"Page":{"media":[{
            "title":{"romaji":"Shouchan no Bouken","english":"The Adventures of Sho-chan","native":"正チャンの冒険",
              "userPreferred":"Shouchan no Bouken"},
            "synonyms":["Sho-chan","The Adventures of Sho-chan"],"status":"FINISHED",
            "description":"A boy and a squirrel.<br><br>\n~!They get home.!~\n<br><br>\n(Source: A Museum)\n<br><br>\n<i>Note: In colour.</i>",
            "startDate":{"year":1923},"countryOfOrigin":"JP","coverImage":{"extraLarge":"https://a/large.jpg"},
            "bannerImage":"https://a/banner.jpg","genres":["Adventure"],
            "tags":[{"name":"Animals","rank":95,"isGeneralSpoiler":false,"isMediaSpoiler":false},
              {"name":"Dream","rank":90,"isGeneralSpoiler":false,"isMediaSpoiler":true},
              {"name":"Travel","rank":66,"isGeneralSpoiler":false,"isMediaSpoiler":false}],
            "averageScore":83,"isAdult":false,
            "staff":{"edges":[{"role":"Story (chs 1-92)","node":{"name":{"userPreferred":"Nobutsune Oda"}}},
              {"role":"Art","node":{"name":{"userPreferred":"Katsuichi Kabashima"}}},
              {"role":"Translator (Polish)","node":{"name":{"userPreferred":"A. Translator"}}}]},
            "externalLinks":[{"site":"Official Site","url":"https://a/ja","language":"Japanese","isDisabled":false},
              {"site":"Twitter","url":"https://a/gone","language":null,"isDisabled":true}]}]}}}"""
        AniListDetails(sites.client).details(at(5)) shouldBe Details(
            title = "Shouchan no Bouken",
            names = listOf(
                Name("The Adventures of Sho-chan", "en"),
                Name("正チャンの冒険", "ja"),
                Name("Sho-chan"),
            ),
            authors = listOf("Nobutsune Oda"),
            artists = listOf("Katsuichi Kabashima"),
            description = "A boy and a squirrel.\n\nNote: In colour.",
            tags = listOf("Adventure", "Animals"),
            status = MangaStatus.Completed,
            cover = "https://a/large.jpg",
            banner = "https://a/banner.jpg",
            originalLanguage = "ja",
            rating = 83,
            year = 1923,
            links = listOf(ExternalLink("Official Site", "https://a/ja", "ja")),
        )
    }

    @Test
    fun `AniList leaves out what it doesn't know, and knows adult ones`() = runBlocking<Unit> {
        sites["/"] = """{"data":{"Page":{"media":[{"title":{"userPreferred":"A"},"isAdult":true,"averageScore":null,
            "startDate":{"year":null},"externalLinks":null,"tags":[],"synonyms":[]}]}}}"""
        AniListDetails(sites.client).details(at(5)) shouldBe Details("A", contentRating = ContentRating.Adults)
        sites["/"] = """{"data":{"Page":{"media":[]}}}"""
        AniListDetails(sites.client).details(at(5)) shouldBe null
    }

    @Test
    fun `Kitsu, with its languages as tags`() = runBlocking<Unit> {
        sites["/api/graphql"] = """{"data":{"findMangaById":{
            "titles":{"preferred":"Shouchan no Bouken","romanized":"Shouchan no Bouken","romanizedLocale":"en-t-ja",
              "original":"正チャンの冒険","originalLocale":"ja-jp","localized":{"en":"The Adventures of Sho-chan"},
              "alternatives":["Sho-chan"]},
            "originLanguages":["ja"],"subtype":"MANGA","status":"CURRENT","ageRating":"G","startDate":"1923-01-25",
            "averageRating":84.62,"description":{"en":"A boy and a squirrel."},
            "posterImage":{"original":{"url":"https://k/poster.jpg"}},"bannerImage":null,
            "staff":{"nodes":[{"role":"Story & Art","person":{"name":"Katsuichi Kabashima"}}]},
            "categories":{"nodes":[{"title":{"en":"Adventure"}},{"title":{"en":"Animals"}}]}}}}"""
        KitsuDetails(sites.client).details(at(5)) shouldBe Details(
            title = "Shouchan no Bouken",
            names = listOf(
                Name("The Adventures of Sho-chan", "en"),
                Name("正チャンの冒険", "ja-jp"),
                Name("Sho-chan"),
            ),
            authors = listOf("Katsuichi Kabashima"),
            artists = listOf("Katsuichi Kabashima"),
            description = "A boy and a squirrel.",
            tags = listOf("Adventure", "Animals"),
            status = MangaStatus.Ongoing,
            cover = "https://k/poster.jpg",
            originalLanguage = "ja",
            contentRating = ContentRating.Everyone,
            rating = 85,
            year = 1923,
        )
        sites["/api/graphql"] = """{"data":{"findMangaById":null}}"""
        KitsuDetails(sites.client).details(at(6)) shouldBe null
    }

    @Test
    fun `Shikimori in Russian, only with links to official pages and encyclopedias`() = runBlocking<Unit> {
        sites["/api/graphql"] = """{"data":{"mangas":[{
            "name":"Shouchan no Bouken","russian":"Приключения Сё-тяна","english":null,"japanese":"正チャンの冒険",
            "synonyms":["Sho-chan"],"kind":"manga","score":8.96,"status":"released","airedOn":{"year":1923},
            "poster":{"originalUrl":"https://s/poster.png"},"licensors":["Издатель"],
            "publishers":[{"name":"Asahi Graph"}],
            "genres":[{"name":"Adventure","russian":"Приключения"},{"name":"Erotica","russian":"Эротика"}],
            "personRoles":[{"rolesEn":["Story"],"person":{"name":"Nobutsune Oda"}},
              {"rolesEn":["Art"],"person":{"name":"Katsuichi Kabashima"}}],
            "externalLinks":[{"kind":"wikipedia","url":"https://ja.wikipedia.org/wiki/a"},
              {"kind":"mangaupdates","url":"https://m/a"}],
            "description":"[character=1]Сё-тян[/character] и белка.[spoiler=конец]Они дома.[/spoiler]"}]}}"""
        ShikimoriDetails(sites.client).details(at(5)) shouldBe Details(
            title = "Shouchan no Bouken",
            names = listOf(Name("Приключения Сё-тяна", "ru"), Name("正チャンの冒険", "ja"), Name("Sho-chan")),
            authors = listOf("Nobutsune Oda"),
            artists = listOf("Katsuichi Kabashima"),
            description = "Сё-тян и белка.",
            tags = listOf("Приключения", "Эротика"),
            status = MangaStatus.Completed,
            cover = "https://s/poster.png",
            originalLanguage = "ja",
            contentRating = ContentRating.Mature,
            rating = 90,
            year = 1923,
            links = listOf(ExternalLink("Wikipedia", "https://ja.wikipedia.org/wiki/a")),
            facts = listOf(Fact(Fact.Kind.MAGAZINE, "Asahi Graph"), Fact(Fact.Kind.LICENSEE, "Издатель")),
        )
        sites["/api/graphql"] = """{"data":{"mangas":[]}}"""
        ShikimoriDetails(sites.client).details(at(6)) shouldBe null
    }

    @Test
    fun `Suwayomi, one of its series without any details too`() = runBlocking<Unit> {
        val nemo = """{"title":"Little Nemo","author":"Winsor McCay","artist":"Winsor McCay, A. Inker",
            "description":"A boy travels every night.\n<b>In colour.</b>","genre":["Fantasy","Adventure"],
            "status":"ON_HIATUS","thumbnailUrl":"/api/v1/manga/2/thumbnail","realUrl":"https://b/nemo",
            "source":{"displayName":"A shop"}}"""
        val bare = """{"title":"Bare","author":null,"artist":null,"description":null,"genre":[],"status":"UNKNOWN",
            "thumbnailUrl":null,"realUrl":null,"source":null}"""
        val server = SuwayomiDetails("http://home:4567", sites.client)
        suspend fun answer(nodes: String): Details? {
            sites["/api/graphql"] = """{"data":{"mangas":{"nodes":[$nodes]}}}"""
            return server.details(at(2))
        }
        answer(nemo) shouldBe Details(
            title = "Little Nemo",
            authors = listOf("Winsor McCay"),
            artists = listOf("Winsor McCay", "A. Inker"),
            description = "A boy travels every night.\nIn colour.",
            tags = listOf("Fantasy", "Adventure"),
            status = MangaStatus.OnHiatus,
            cover = "http://home:4567/api/v1/manga/2/thumbnail",
            links = listOf(ExternalLink("A shop", "https://b/nemo")),
        )
        answer(bare) shouldBe Details(title = "Bare")
        answer("") shouldBe null
    }

    @Test
    fun `an answer with errors is a failure, not a series that isn't there`() = runBlocking<Unit> {
        sites["/"] = """{"data":null,"errors":[{"message":"Down"}]}"""
        shouldThrow<IOException> { AniListDetails(sites.client).details(at(5)) }
        sites.set("/", 400, """{"errors":[{"message":"No such thing"}]}""")
        shouldThrow<Refused> { AniListDetails(sites.client).details(at(5)) }.words shouldBe "No such thing"
    }
}
