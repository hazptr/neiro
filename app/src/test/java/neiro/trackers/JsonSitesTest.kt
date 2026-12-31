package neiro.trackers

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import neiro.track.MangaBakaCatalog
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus

/** The answers have the shape of the sites' real ones, cut down, about series in the public domain. */
class JsonSitesTest {
    private val sites = AnsweringSites()

    @Test
    fun `MyAnimeList, whose ages are among its genres`() = runBlocking<Unit> {
        fun answer(nsfw: String, genre: String) = """{"id":5,"title":"Meongteongguri",
            "main_picture":{"medium":"https://m/5.jpg","large":"https://m/5l.jpg"},
            "alternative_titles":{"synonyms":["The Fool"],"en":"","ja":"멍텅구리"},"start_date":"1924-10-13",
            "synopsis":"Choi goes courting.\n\n[Written by MAL Rewrite]","mean":8.54,"nsfw":"$nsfw",
            "genres":[{"id":4,"name":"Comedy"},{"id":49,"name":"$genre"}],"media_type":"manhwa","status":"finished",
            "authors":[{"node":{"id":1,"first_name":"","last_name":"Sang-hyup"},"role":"Story"},
              {"node":{"id":2,"first_name":"Soo-hyun","last_name":"Noh"},"role":"Art"}],
            "serialization":[{"node":{"id":3,"name":"Chosun Ilbo"}}]}"""
        sites["/v2/manga/5"] = answer(nsfw = "white", genre = "Romance")
        val site = MyAnimeListDetails(sites.http)
        site.details(at(5)) shouldBe Details(
            title = "Meongteongguri",
            names = listOf(Name("멍텅구리", "ko"), Name("The Fool")),
            authors = listOf("Sang-hyup"),
            artists = listOf("Soo-hyun Noh"),
            description = "Choi goes courting.",
            tags = listOf("Comedy", "Romance"),
            status = MangaStatus.Completed,
            cover = "https://m/5l.jpg",
            originalLanguage = "ko",
            rating = 85,
            year = 1924,
            facts = listOf(Fact(Fact.Kind.MAGAZINE, "Chosun Ilbo")),
        )
        sites["/v2/manga/5"] = answer(nsfw = "gray", genre = "Erotica")
        site.details(at(5))?.contentRating shouldBe ContentRating.Mature
        sites["/v2/manga/5"] = answer(nsfw = "gray", genre = "Hentai")
        site.details(at(5))?.contentRating shouldBe ContentRating.Adults
        sites["/v2/manga/7"] = """{"id":7,"title":"Bare","media_type":"manga","status":"not_yet_published"}"""
        site.details(at(7)) shouldBe Details("Bare", status = MangaStatus.Upcoming, originalLanguage = "ja")
        site.details(at(6)) shouldBe null
    }

    @Test
    fun `MangaUpdates, with the tags most agree on`() = runBlocking<Unit> {
        sites["/v1/series/5"] = """{"title":"Little Nemo",
            "associated":[{"title":"Le petit Nemo (French)"},{"title":"Nemo (McCay)"},{"title":"Маленький Немо"}],
            "description":"From The Herald:  \nA boy travels every night.\n\n**Official Translations:**  \nFrench: [One](https://o/1), [Two](https://t/(2)_3)\n\nNote: See *here*.",
            "image":{"url":{"original":"https://u/i5.jpg","thumb":"https://u/t5.jpg"}},"type":"French","year":"1905",
            "bayesian_rating":8.47,"genres":[{"genre":"Fantasy"},{"genre":"Mature"}],
            "categories":[{"category":"Dream/s","votes":40},{"category":"Bed/s","votes":19},
              {"category":"Travel","votes":25}],
            "status":"2 Volumes (Hiatus)\n9 Volumes (Reprint - Ongoing)",
            "authors":[{"name":"MCCAY Winsor","type":"Author"},{"name":"MCCAY Winsor","type":"Artist"}],
            "publishers":[{"publisher_name":"Herald","type":"Original"},{"publisher_name":"Pierrot","type":"French"},
              {"publisher_name":"Reprints","type":"English"}],
            "publications":[{"publication_name":"Sunday Herald"}]}"""
        MangaUpdatesDetails(sites.http).details(at(5)) shouldBe Details(
            title = "Little Nemo",
            names = listOf(Name("Le petit Nemo", "fr"), Name("Nemo (McCay)"), Name("Маленький Немо")),
            authors = listOf("MCCAY Winsor"),
            artists = listOf("MCCAY Winsor"),
            description = "A boy travels every night.\n\nNote: See here.",
            tags = listOf("Fantasy", "Mature", "Dream", "Travel"),
            status = MangaStatus.OnHiatus,
            cover = "https://u/i5.jpg",
            originalLanguage = "fr",
            contentRating = ContentRating.Mature,
            rating = 85,
            year = 1905,
            facts = listOf(
                Fact(Fact.Kind.PUBLISHER, "Herald"),
                Fact(Fact.Kind.LICENSEE, "Reprints"),
                Fact(Fact.Kind.MAGAZINE, "Sunday Herald"),
            ),
        )
    }

    @Test
    fun `Hikka in Ukrainian, in English where it has no other`() = runBlocking<Unit> {
        fun answer(ukrainian: String) = """{"authors":[{"roles":[{"name_en":"Story"},{"name_en":"Art"}],
              "person":{"name_native":"樺島 勝一","name_ua":"Кабашіма Кацуічі","name_en":"Katsuichi Kabashima"}}],
            "magazines":[{"name_en":"Asahi Graph"}],
            "external":[{"url":"https://uk.wikipedia.org/wiki/a","text":"Wikipedia","type":"general"},
              {"url":"https://r/a","text":"A reader","type":"read"}],
            "genres":[{"name_ua":"Пригоди","name_en":"Adventure"},{"name_ua":null,"name_en":"Animals"}],
            "title_original":"Shouchan no Bouken","title_native":"正チャンの冒険","title_en":null,"title_ua":"Сьо-тян",
            "synopsis_en":"A boy and [Squirrel](https://h/c/1).\n\nSource [MyAnimeList](https://m/5)",
            "synopsis_ua":$ukrainian,"media_type":"manga","synonyms":[],"status":"ongoing",
            "image":"https://h/5.jpg","year":1923,"score":7.06}"""
        sites["/manga/sho-1a"] = answer("\"Його ім’я — [Сьо](https://h/c/2).&#x20;\\n\\nДжерело [Музей](https://m/1)\"")
        val site = HikkaDetails(sites.http)
        val at = at(0, "https://hikka.io/manga/sho-1a")
        site.details(at) shouldBe Details(
            title = "Сьо-тян",
            names = listOf(Name("正チャンの冒険", "ja"), Name("Shouchan no Bouken")),
            authors = listOf("Кабашіма Кацуічі"),
            artists = listOf("Кабашіма Кацуічі"),
            description = "Його ім’я — Сьо.",
            tags = listOf("Пригоди", "Animals"),
            status = MangaStatus.Ongoing,
            cover = "https://h/5.jpg",
            originalLanguage = "ja",
            rating = 71,
            year = 1923,
            links = listOf(ExternalLink("Wikipedia", "https://uk.wikipedia.org/wiki/a")),
            facts = listOf(Fact(Fact.Kind.MAGAZINE, "Asahi Graph")),
        )
        sites["/manga/sho-1a"] = answer("null")
        site.details(at)?.description shouldBe "A boy and Squirrel."
    }

    @Test
    fun `MangaBaka, by the entry a double was merged into`() = runBlocking<Unit> {
        sites["/v1/series/4"] = """{"status":200,"data":{"id":4,"state":"merged","merged_with":5}}"""
        sites["/v1/series/5"] = """{"status":200,"data":{"id":5,"state":"active","merged_with":null,
            "title":"Little Nemo","native_title":"Little Nemo","romanized_title":null,
            "titles":[{"language":"es-la","title":"El pequeño Nemo"},{"language":"unknown","title":"Nemo"}],
            "authors":["Winsor McCay"],"artists":["Winsor McCay"],
            "description":"A boy travels every night.\n\n*Source: The Herald, Vol. 1*\n",
            "tags_v2":[{"name":"Travel","is_spoiler":false,"is_genre":false,"weight":"core"},
              {"name":"Fantasy","is_spoiler":false,"is_genre":true,"weight":"defining"},
              {"name":"Waking up","is_spoiler":true,"is_genre":false,"weight":"core"},
              {"name":"Beds","is_spoiler":false,"is_genre":false,"weight":"incidental"}],
            "status":"releasing","cover":{"raw":{"url":"https://b/5"}},"original_language":"en",
            "content_rating":"suggestive","rating":91.49,"year":1905,
            "links_v2":[{"url":"https://p/nemo","name_display":"Herald","language":"en"}],
            "publishers":[{"name":"Herald","type":"Original"},{"name":"Pierrot","type":"Other"}],"type":"other"}}"""
        val catalog =
            MangaBakaCatalog(mockk { every { client } returns sites.client }, Json { ignoreUnknownKeys = true })
        val site = MangaBakaDetails(catalog)
        site.details(at(4)) shouldBe Details(
            title = "Little Nemo",
            names = listOf(Name("El pequeño Nemo", "es-419"), Name("Nemo")),
            authors = listOf("Winsor McCay"),
            artists = listOf("Winsor McCay"),
            description = "A boy travels every night.",
            tags = listOf("Fantasy", "Travel"),
            status = MangaStatus.Ongoing,
            cover = "https://b/5",
            originalLanguage = "en",
            contentRating = ContentRating.Teen,
            rating = 91,
            year = 1905,
            links = listOf(ExternalLink("Herald", "https://p/nemo", "en")),
            facts = listOf(Fact(Fact.Kind.PUBLISHER, "Herald")),
        )
        site.details(at(6)) shouldBe null
    }

    /** From its own description, as it answers only with a login. */
    @Test
    fun `Comick, by its own form of the id`() = runBlocking<Unit> {
        sites["/integrations/v1/titles/h5"] = """{"data":{"title":"Meongteongguri",
            "titles":[{"title":"멍텅구리","lang":"ko"}],"description":"Choi goes courting.","status":4,
            "cover_url":"https://c/5.jpg","country":"kr","bayesian_rating":"8.1","year":1924}}"""
        ComickDetails(sites.http) { "h$it" }.details(at(5)) shouldBe Details(
            title = "Meongteongguri",
            names = listOf(Name("멍텅구리", "ko")),
            description = "Choi goes courting.",
            status = MangaStatus.OnHiatus,
            cover = "https://c/5.jpg",
            originalLanguage = "ko",
            rating = 81,
            year = 1924,
        )
    }

    private val sho = """{"date":"1924-07-01","name":"正チャンの冒険","name_cn":"小正历险记","nsfw":true,
        "images":{"large":"https://l/5.jpg","small":"https://l/s5.jpg"},"summary":"少年和松鼠。\r\n　　彩色。",
        "tags":[{"name":"冒险","count":100,"total_count":5277},{"name":"漫画","count":90,"total_count":418266},
          {"name":"1923","count":80,"total_count":1330},{"name":"织田小星","count":70,"total_count":71},
          {"name":"动物","count":9,"total_count":5000}],
        "infobox":[{"key":"别名","value":[{"k":"英文","v":"Sho-chan"}]},{"key":"原作","value":"織田小星（1-）"},
          {"key":"作画","value":"樺島勝一"},{"key":"出版社","value":"朝日新聞社、講談社"},
          {"key":"连载杂志","value":"アサヒグラフ→朝日新聞"},{"key":"开始","value":"1923年1月号"},
          {"key":"链接","value":[{"k":"Wikipedia","v":"https://ja.wikipedia.org/wiki/a"},{"v":"none"}]}],
        "rating":{"rank":88,"total":1242,"score":6.5},"meta_tags":["漫画","日本","已完结"]}"""

    @Test
    fun `Bangumi, an adult one with the login it takes`() = runBlocking<Unit> {
        val own = AnsweringSites().apply { set("/v0/subjects/5", sho) }
        var login: SiteHttp? = null
        val site = BangumiDetails(sites.http) { login }
        shouldThrow<HttpException> { site.details(at(5)) }.code shouldBe 401
        login = own.http
        site.details(at(6)) shouldBe null
        site.details(at(5)) shouldBe Details(
            title = "正チャンの冒険",
            names = listOf(Name("小正历险记", "zh"), Name("Sho-chan")),
            authors = listOf("織田小星"),
            artists = listOf("樺島勝一"),
            description = "少年和松鼠。\n彩色。",
            tags = listOf("冒险"),
            status = MangaStatus.Completed,
            cover = "https://l/5.jpg",
            originalLanguage = "ja",
            contentRating = ContentRating.Adults,
            rating = 65,
            year = 1923,
            links = listOf(ExternalLink("Wikipedia", "https://ja.wikipedia.org/wiki/a")),
            facts = listOf(
                Fact(Fact.Kind.PUBLISHER, "朝日新聞社"),
                Fact(Fact.Kind.PUBLISHER, "講談社"),
                Fact(Fact.Kind.MAGAZINE, "アサヒグラフ"),
                Fact(Fact.Kind.MAGAZINE, "朝日新聞"),
            ),
        )
    }

    @Test
    fun `Bangumi is asked without the login first`() = runBlocking<Unit> {
        sites["/v0/subjects/5"] = sho
        BangumiDetails(sites.http) { error("Not needed") }.details(at(5))?.title shouldBe "正チャンの冒険"
    }
}
