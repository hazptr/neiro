package neiro.track

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker

class MangaBakaCatalogTest {

    private val answers = HashMap<String, Pair<Int, String>>()
    private val client = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val url = chain.request().url
            val (code, body) = answers[url.encodedPath.removePrefix("/v1/")] ?: (404 to "{}")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(body.toResponseBody()).build()
        },
    ).build()
    private val catalog = MangaBakaCatalog(
        mockk { every { client } returns this@MangaBakaCatalogTest.client },
        Json { ignoreUnknownKeys = true },
    )

    private fun entry(id: Int, merged: Int? = null) = """{"id":$id,"type":"manga","state":"active","merged_with":$merged,
        "titles":[{"title":"Harbour","language":"en"}],"authors":null,"artists":["A B"],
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
        MangaBakaCatalog.idOn(MangaTracker.MangaUpdates, "pb8uwds") shouldBe "${"pb8uwds".toLong(36)}"
        MangaBakaCatalog.idOn(MangaTracker.MangaUpdates, "55099564912") shouldBe "55099564912"
        answers["series/3"] = 200 to """{"data":${entry(3, merged = 1)}}"""
        answers["series/1"] = 200 to """{"data":${entry(1)}}"""
        catalog.byId(MangaTracker.MangaBaka, "3").single().id shouldBe 1
    }

    @Test
    fun `what it doesn't know is nothing, a failure is a failure`() = runBlocking<Unit> {
        catalog.byId(MangaTracker.AniList, "6") shouldBe emptyList()
        catalog.byId(MangaTracker.Hikka, "x") shouldBe emptyList()
        answers["series/search"] = 429 to "{}"
        shouldThrow<HttpException> { catalog.byTitle("Harbour") }.code shouldBe 429
    }
}
