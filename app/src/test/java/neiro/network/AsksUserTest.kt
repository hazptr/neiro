package neiro.network

import android.webkit.WebView
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeQueue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class AsksUserTest {

    private val asked = CopyOnWriteArrayList<Pair<String, AsksUser?>>()
    private var onTheWay: () -> Unit = {}
    private val app = OkHttpClient.Builder().followAsker().build()
    private val answer = Interceptor { chain ->
        asked += chain.request().url.encodedPath to AsksUser.of(chain.call())
        onTheWay()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("").code(200)
            .body("".toResponseBody()).build()
    }

    /** As an extension makes its own. */
    private val client = app.newBuilder().addInterceptor(answer).build()

    private fun call(path: String, of: OkHttpClient = client) =
        of.newCall(Request.Builder().url("https://neiro.invalid/$path").build())

    @Test
    fun `a request knows what it was made for`() = runBlocking<Unit> {
        val asker = AsksUser()
        withContext(asker.context) {
            call("page").await().close()
            withContext(Dispatchers.IO) { async { call("async").await().close() }.await() }
            // As Mihon does it for the older sources
            call("again").clone().await().close()
            call("own").execute().close()
        }
        launch(Dispatchers.IO) { call("cover").await().close() }.join()
        asked.toList() shouldBe listOf(
            "/page" to asker,
            "/async" to asker,
            "/again" to asker,
            "/own" to asker,
            "/cover" to null,
        )
        AsksUser.here() shouldBe null
    }

    @Test
    fun `one made on the way of another is for the same`() = runBlocking<Unit> {
        val asker = AsksUser()
        val site = app.newBuilder().addInterceptor { chain ->
            call("token").execute().close()
            chain.proceed(chain.request())
        }.addInterceptor(answer).build()
        withContext(asker.context) { call("page", site).await().close() }
        // On a thread that did so before
        call("cover", site).await().close()
        asked.toList().map { it.second } shouldBe listOf(asker, asker, null, null)
    }

    @Test
    fun `the time a request may take stands still while the user is asked`() = runBlocking<Unit> {
        val isCut = CountDownLatch(1)
        val short = client.newBuilder().callTimeout(300.milliseconds).eventListener(
            object : EventListener() {
                override fun canceled(call: Call) = isCut.countDown()
            },
        ).build()
        lateinit var call: Call
        onTheWay = { CountDownLatch(1).awaitUser(call, within = 700.milliseconds) }
        call = call("page", short)
        call.await().code shouldBe 200
        isCut.count shouldBe 1

        // And goes on after
        onTheWay = {
            CountDownLatch(1).awaitUser(call, within = 1.milliseconds)
            isCut.await(5, TimeUnit.SECONDS) shouldBe true
        }
        call = call("page", short)
        val _ = shouldThrow<IOException> { call.await().use { it.body.string() } }
    }

    @Test
    fun `nobody waits for a user who doesn't answer, or who left`() {
        val call = call("page")
        (measureTime { CountDownLatch(1).awaitUser(call, within = 300.milliseconds) } < 3.seconds) shouldBe true
        call.cancel()
        (measureTime { CountDownLatch(1).awaitUser(call) } < 3.seconds) shouldBe true
    }

    private var isOn = true
    private val queue = CloudflareChallengeQueue(mockk { every { showCloudflareChallenges.get() } answers { isOn } })
    private val cancelled = ArrayList<String>()

    private fun check(host: String, asker: AsksUser?) =
        CloudflareChallenge(host, mockk<WebView>(), asker) { cancelled += host }

    @Test
    fun `only what the user does asks him, and only while he sees the app`() = runBlocking<Unit> {
        val asker = AsksUser()
        queue.add(check("a", asker)) shouldBe false
        val screen = launch(Dispatchers.Unconfined) { queue.challenges.collect {} }
        queue.add(check("cover", null)) shouldBe false
        queue.add(check("a", asker)) shouldBe true
        isOn = false
        queue.add(check("b", asker)) shouldBe false
        screen.cancel()
        queue.challenges.value.map { it.host } shouldBe listOf("a")
    }

    @Test
    fun `one Cancel is for all that the same asks`() = runBlocking<Unit> {
        val screen = launch(Dispatchers.Unconfined) { queue.challenges.collect {} }
        val search = AsksUser()
        val series = AsksUser()
        val first = check("a", search)
        listOf(first, check("b", search), check("c", series), check("d", search)).forEach {
            queue.start(it)
            queue.add(it) shouldBe true
        }
        queue.turnDown(first)
        cancelled shouldBe listOf("a", "b", "d")
        // What it asks later
        queue.add(check("e", search)) shouldBe false
        // What he does next
        queue.add(check("e", AsksUser())) shouldBe true
        search.again()
        queue.canAsk(search) shouldBe true
        screen.cancel()
    }

    @Test
    fun `a site turned down for what goes on by itself rests there, and no other`() = runBlocking<Unit> {
        val screen = launch(Dispatchers.Unconfined) { queue.challenges.collect {} }
        AsksUser.inBackground { call("cover").await().close() }
        val background = asked.single().second
        val first = check("a", background)
        queue.add(first) shouldBe true
        queue.add(check("b", background)) shouldBe true
        // It has a line of its own to tap, and never tries again for that
        queue.canAsk(background) shouldBe false
        queue.turnDown(first)
        cancelled shouldBe listOf("a")
        queue.add(check("a", background)) shouldBe false
        queue.add(check("c", background)) shouldBe true
        queue.add(check("a", AsksUser())) shouldBe true
        screen.cancel()
    }

    @Test
    fun `one that is passed goes on without him`() = runBlocking<Unit> {
        val screen = launch(Dispatchers.Unconfined) { queue.challenges.collect {} }
        val check = check("a", AsksUser())
        queue.start(check)
        queue.add(check) shouldBe true
        queue.verify(listOf(check.host))
        queue.answered(check)
        queue.challenges.value shouldBe emptyList()
        queue.verifying.value shouldBe emptySet()
        queue.running.value shouldBe listOf(check)
        queue.remove(check)
        queue.running.value shouldBe emptyList()
        screen.cancel()
    }
}
