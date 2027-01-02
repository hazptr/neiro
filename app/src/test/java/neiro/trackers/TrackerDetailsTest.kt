package neiro.trackers

import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.comick.Comick
import eu.kanade.tachiyomi.data.track.kavita.Kavita
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeListApi
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import neiro.network.CheckNeeded
import neiro.track.AnimePlanet
import neiro.track.AnimePlanetApi
import neiro.track.MangaBakaCatalog
import neiro.trackers.TrackerDetails.Answer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tachiyomi.domain.track.model.Track
import java.io.IOException
import java.net.UnknownHostException

class TrackerDetailsTest {
    private val sites = AnsweringSites()
    private var source: HttpSource? = mockk {
        every { baseUrl } returns "http://home/"
        every { client } returns sites.client
        every { headers } returns headersOf()
    }
    private val all = HashMap<Long, BaseTracker>()
    private val loggedIn = mutableSetOf<Long>()
    private val ofComick = tracker<Comick>(12).apply {
        every { interceptor } returns mockk()
        every { restoreToken() } returns mockk()
    }
    private val ofKavita = tracker<Kavita>(8).apply {
        every { client } returns sites.client
        every { interceptor } returns mockk()
    }
    private val ofAnimePlanet = tracker<AnimePlanet>(1001)
    private val trackers = mockk<TrackerManager> {
        every { myAnimeList } returns tracker(1)
        every { aniList } returns tracker(2)
        every { kitsu } returns tracker(3)
        every { shikimori } returns tracker(4)
        every { bangumi } returns tracker(5)
        every { komga } returns tracker(6)
        every { mangaUpdates } returns tracker(7)
        every { kavita } returns ofKavita
        every { suwayomi } returns tracker(9)
        every { hikka } returns tracker(10)
        every { mangaBaka } returns tracker(11)
        every { comick } returns ofComick
        every { animePlanet } returns ofAnimePlanet
        every { this@mockk.get(any<Long>()) } answers { all[firstArg<Long>()] }
    }

    private inline fun <reified T : BaseTracker> tracker(id: Long): T = mockk {
        every { this@mockk.id } returns id
        every { isLoggedIn } answers { id in loggedIn }
        all[id] = this
    }

    private val details: TrackerDetails

    init {
        mockkObject(MyAnimeListApi)
        every { MyAnimeListApi.authUrl() } returns mockk { every { getQueryParameter("client_id") } returns "ours" }
        val network = mockk<NetworkHelper> { every { client } returns sites.client }
        details = TrackerDetails(
            trackers,
            network,
            MangaBakaCatalog(network, Json { ignoreUnknownKeys = true }),
            mockk { coEvery { await(1) } returns mockk { every { source } returns 100 } },
            mockk { coEvery { get(100) } answers { source } },
        )
    }

    private suspend fun ask(tracker: Long, url: String = "") =
        details.of(Track(1, 1, tracker, 5, null, "", 0.0, 0.0, 0, 0, 0, 0.0, url, null, null, false))

    @Test
    fun `each is asked at its own site`() = runBlocking<Unit> {
        sites["/v1/series/5"] = """{"title":"Little Nemo"}"""
        ask(7) shouldBe Answer.Found(Details("Little Nemo"))
        sites.asked.single().url.host shouldBe "api.mangaupdates.com"
        sites["/v2/manga/5"] = """{"title":"Little Nemo"}"""
        ask(1) shouldBe Answer.Found(Details("Little Nemo"))
        sites.asked.last().header("X-MAL-CLIENT-ID") shouldBe "ours"
    }

    @Test
    fun `what went wrong is told apart`() = runBlocking<Unit> {
        ask(7) shouldBe Answer.None
        sites.set("/v1/series/5", 401, "")
        ask(7) shouldBe null
        sites.set("/v1/series/5", 400, """{"message":"Not that one"}""")
        ask(7) shouldBe Answer.None
        listOf(500 to "", 429 to "", 200 to "<html>").forEach { (code, body) ->
            sites.set("/v1/series/5", code, body)
            ask(7) shouldBe Answer.Failed(isUnreached = false)
        }
        sites.broken = UnknownHostException()
        ask(7) shouldBe Answer.Failed(isUnreached = true)
        ask(2) shouldBe Answer.Failed(isUnreached = true)
    }

    @Test
    fun `those that take a login are only asked with one, the others always`() = runBlocking<Unit> {
        val needLogin = setOf(6L, 8L, 9L, 12L)
        all.keys.filterNot(details::canAnswer).toSet() shouldBe needLogin
        needLogin.forEach { ask(it, "http://before/api/v1/series/A") shouldBe null }
        sites.asked shouldBe emptyList()
        loggedIn += all.keys
        all.keys.filterNot(details::canAnswer) shouldBe emptyList()
        every { ofComick.restoreToken() } returns null
        all.keys.filterNot(details::canAnswer) shouldBe listOf(12L)
        details.canAnswer(99) shouldBe false
    }

    @Test
    fun `one that wants a login after all is left out`() = runBlocking<Unit> {
        // One of the adult ones, or none
        ask(5) shouldBe null
        coEvery { ofAnimePlanet.page(any()) } throws AnimePlanetApi.SignedOut("Out")
        ask(1001) shouldBe null
        coEvery { ofAnimePlanet.page(any()) } throws CheckNeeded("Check")
        ask(1001) shouldBe Answer.Failed(isUnreached = true)
    }

    @Test
    fun `a series that isn't tracked can be asked for too`() = runBlocking<Unit> {
        sites["/v1/series/5"] = """{"data":{"title":"Little Nemo"}}"""
        details.of(11, at(5)) shouldBe Answer.Found(Details("Little Nemo"))
    }

    @Test
    fun `a server is asked through its source, and not without one`() = runBlocking<Unit> {
        loggedIn += listOf(6L, 9L)
        sites["/api/v1/series/A"] = """{"metadata":{"title":"Little Nemo"}}"""
        ask(6, "http://before/api/v1/series/A") shouldNotBe Answer.None
        sites.asked.last().url.toString() shouldBe "http://home/api/v1/series/A"
        source = null
        ask(6, "http://before/api/v1/series/A") shouldBe Answer.None
        ask(9) shouldBe Answer.None
    }

    @Test
    fun `a link or server without an address has nothing`() = runBlocking<Unit> {
        loggedIn += listOf(6L, 8L, 9L)
        for (url in listOf("", "somewhere", "https://hikka.io/")) ask(10, url) shouldBe Answer.None
        for (url in listOf("", "somewhere")) ask(8, url) shouldBe Answer.None
        every { source!!.baseUrl } returns ""
        ask(6, "/api/v1/series/A") shouldBe Answer.None
        ask(9) shouldBe Answer.None
        sites.asked shouldBe emptyList()
    }

    @Test
    fun `leaving stops it`() {
        coEvery { ofAnimePlanet.page(any()) } throws CancellationException()
        assertThrows<CancellationException> { runBlocking { ask(1001) shouldBe null } }
        coEvery { ofAnimePlanet.page(any()) } throws IOException()
        runBlocking { ask(1001) } shouldBe Answer.Failed(isUnreached = false)
    }
}
