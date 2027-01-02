package neiro.track

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class MangaBakaCatalogTest {

    private val answers = HashMap<String, Pair<Int, String>>()
    private var retryAfter = "0"
    private var requests = 0
    private val client = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val url = chain.request().url
            val (code, body) = answers[url.encodedPath.removePrefix("/v1/")] ?: (404 to "{}")
            requests++
            Response.Builder().header(
                "Retry-After",
                retryAfter,
            ).request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody()).build()
        },
    ).build()
    private val catalog = MangaBakaCatalog(
        mockk { every { client } returns this@MangaBakaCatalogTest.client },
        Json { ignoreUnknownKeys = true },
    )

    private fun entry(id: Int, merged: Int? = null) =
        """{"id":$id,"type":"manga","state":"active","merged_with":$merged,
        "source":{"anilist":{"id":5,"rating":9.1},"anime_planet":{"id":"harbour"},"kitsu":{"id":null},
        "manga_updates":{"id":"pb8uwds"},"my_anime_list":null}}"""

    @Test
    fun `an entry has the ids the trackers' own search takes`() = runBlocking<Unit> {
        answers["source/anilist/5"] = 200 to """{"data":{"series":[${entry(1)}]}}"""
        catalog.byId(MangaTracker.AniList, "5").single().ids shouldBe mapOf(
            MangaTracker.MangaBaka to "1",
            MangaTracker.AniList to "5",
            MangaTracker.AnimePlanet to "harbour",
            MangaTracker.MangaUpdates to "${"pb8uwds".toLong(36)}",
        )
    }

    @Test
    fun `it is asked for its own form of an id, and follows a merged entry`() = runBlocking<Unit> {
        answers["source/manga-updates/pb8uwds"] = 200 to """{"data":{"series":[${entry(1)}]}}"""
        catalog.byId(MangaTracker.MangaUpdates, "${"pb8uwds".toLong(36)}").single().id shouldBe 1
        fun named(id: String) = EntryIds.named(Manga.create().copy(trackers = mapOf(MangaTracker.MangaUpdates to id)))
        named("pb8uwds").values.single() shouldBe "${"pb8uwds".toLong(36)}"
        named("55099564912").values.single() shouldBe "55099564912"
        answers["series/3"] = 200 to """{"data":${entry(3, merged = 1)}}"""
        answers["series/1"] = 200 to """{"data":${entry(1)}}"""
        catalog.byId(MangaTracker.MangaBaka, "3").single().id shouldBe 1
    }

    @Test
    fun `what it doesn't know is nothing, a failure is a failure`() = runBlocking<Unit> {
        catalog.byId(MangaTracker.AniList, "6") shouldBe emptyList()
        catalog.byId(MangaTracker.Hikka, "x") shouldBe emptyList()
        answers["source/anilist/7"] = 429 to "{}"
        shouldThrow<HttpException> { catalog.byId(MangaTracker.AniList, "7") }.code shouldBe 429
    }

    @Test
    fun `a search gives all names, the year and the cover, and does without them`() = runBlocking<Unit> {
        answers["series/search"] = 200 to """{"status":200,"pagination":{},"data":[
            {"id":1,"type":"manga","merged_with":null,"title":"Harbour","native_title":"港","romanized_title":"Minato",
            "secondary_titles":{"en":[{"type":"alternative","title":"The Harbour"}],"fr":null},
            "titles":[{"title":"Le Port"}],"year":2019,"cover":{"raw":{},"x150":{"x1":"1","x2":"2","x3":"3"}},
            "source":{"anilist":{"id":5}}},{"id":2,"type":"novel"}]}"""
        val (full, bare) = catalog.search("Harbour")
        full.names shouldBe listOf("Harbour", "港", "Minato", "The Harbour", "Le Port")
        Match.of(full) shouldBe Match(
            title = "Harbour",
            type = "manga",
            year = 2019,
            cover = "2",
            ids = mapOf(MangaTracker.MangaBaka to "1", MangaTracker.AniList to "5"),
        )
        bare.names shouldBe emptyList()
    }

    @Test
    fun `it is left alone as long as it wants, and asked nothing more when that is too long`() = runBlocking<Unit> {
        retryAfter = "1"
        answers["source/anilist/5"] = 429 to "{}"
        val began = TimeSource.Monotonic.markNow()
        shouldThrow<HttpException> { catalog.byId(MangaTracker.AniList, "5") }
        (began.elapsedNow() >= 1.seconds) shouldBe true
        requests shouldBe 2

        retryAfter = "3600"
        delay(1.seconds)
        repeat(2) { shouldThrow<HttpException> { catalog.byId(MangaTracker.AniList, "5") }.code shouldBe 429 }
        requests shouldBe 3
        (catalog.restsFor > 59.minutes) shouldBe true
    }
}
