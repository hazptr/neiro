package neiro.flows

import android.app.Application
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeQueue
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import neiro.network.AsksUser
import neiro.network.followAsker
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration
import kotlin.concurrent.thread

/** Not the whole app: requests through the real interceptor, with a fake WebView, where the time is real. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(
    sdk = [37],
    application = Application::class,
    shadows = [CheckPage::class, WorldsOfPages::class, WebViewParts::class],
)
class CheckRequestsFlow {
    private val main = shadowOf(Looper.getMainLooper())
    private val queue = CloudflareChallengeQueue(mockk { every { showCloudflareChallenges.get() } returns true })
    private val screen = Job()
    private val jar = AndroidCookieJar()

    /** Whether the site is content with a request that has the cookie. */
    private var holds = true

    private fun client() = OkHttpClient.Builder().cookieJar(jar)
        .callTimeout(Duration.ofMinutes(1)).followAsker()
        .addInterceptor(
            CloudflareInterceptor(RuntimeEnvironment.getApplication(), jar, queue, CoroutineScope(screen)) { "Agent" },
        )
        .addInterceptor { chain ->
            val isIn = holds && jar.get(chain.request().url).any { it.name == "cf_clearance" }
            if (chain.call().isCanceled()) throw java.io.IOException("Canceled")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
                .apply {
                    if (isIn) {
                        code(
                            200,
                        )
                    } else {
                        code(403).header("cf-mitigated", "challenge").header("Server", "cloudflare")
                    }
                }
                .body("".toResponseBody()).build()
        }.build()

    private inner class Asked(host: String, asker: AsksUser, client: OkHttpClient) {
        @Volatile lateinit var call: Call

        @Volatile var result: Result<Int>? = null

        init {
            val _ = thread {
                result = runCatching {
                    runBlocking(asker.context) {
                        call = client.newCall(Request.Builder().url("https://$host/api").build())
                        call.await().use { it.code }
                    }
                }
            }
        }
    }

    private fun until(what: String, step: () -> Unit = { main.idle() }, isSo: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!isSo()) {
            check(System.currentTimeMillis() < end) { "Never: $what" }
            step()
            Thread.sleep(5)
        }
    }

    @Before
    fun install() {
        CheckPages.opened.clear()
        CheckPages.listeners.clear()
        CookieManager.getInstance().removeAllCookies(null)
        CheckPages.install(RuntimeEnvironment.getApplication())
        val _ = CoroutineScope(screen + Dispatchers.Unconfined).launch { queue.challenges.collect {} }
    }

    @After
    fun leave() = screen.cancel()

    @Test
    fun `a screen left before the check wants a tap shows none`() {
        val asked = Asked("a.example", AsksUser(), client())
        until("page opened", { main.runOneTask() }) { CheckPages.opened.isNotEmpty() }
        asked.call.cancel()
        main.idle()
        until("over") { asked.result != null || queue.challenges.value.isNotEmpty() }
        val began = System.currentTimeMillis()
        val isShown = queue.challenges.value.isNotEmpty()
        val end = began + 40_000
        while (queue.challenges.value.isNotEmpty() && System.currentTimeMillis() < end) {
            main.idle()
            Thread.sleep(20)
        }
        assertFalse(isShown)
    }

    @Test
    fun `a check that is passed counts though the address itself answers a WebView with an error`() {
        val asked = Asked("a.example", AsksUser(), client())
        until("shown") { queue.challenges.value.isNotEmpty() }
        val page: WebView = queue.challenges.value.single().webView
        CookieManager.getInstance().setCookie("https://a.example/api", "cf_clearance=1")
        // As Android does it for the site's own 401, 403 or 404
        shadowOf(page).webViewClient.onReceivedHttpError(
            page,
            mockk<WebResourceRequest> { every { isForMainFrame } returns true },
            mockk<WebResourceResponse> { every { responseHeaders } returns emptyMap() },
        )
        until("over", {}) { asked.result != null || asked.call.isCanceled() || CheckPages.waiting == 0 }
        shadowOf(page).webViewClient.onPageFinished(page, "https://a.example/api")
        until("over") { asked.result != null }
        assertEquals(Result.success(200), asked.result)
    }

    @Test
    fun `a site that a passed check doesn't open is not shown for every request`() {
        holds = false
        val asker = AsksUser()
        val client = client()
        var shown = 0
        repeat(4) {
            val asked = Asked("a.example", asker, client)
            until("shown or refused") { queue.challenges.value.isNotEmpty() || asked.result != null }
            if (asked.result == null) {
                shown++
                CheckPages.pass()
            }
            until("over") { asked.result != null && CheckPages.open.isEmpty() && queue.challenges.value.isEmpty() }
        }
        assertEquals(1, shown)
    }

    @Test
    fun `one that failed out of sight doesn't end what is shown for the same search`() {
        val search = AsksUser()
        val client = client()
        val first = Asked("a.example", search, client)
        until("shown") { queue.challenges.value.size == 1 }
        val second = Asked("b.example", search, client)
        until("queued") { queue.challenges.value.size == 2 }
        CheckPages.say(queue.challenges.value[1].webView, "fail")
        until("over") { second.result != null && queue.challenges.value.size == 1 }
        val third = Asked("c.example", search, client)
        until("queued or refused") { queue.challenges.value.size == 2 || third.result != null }
        assertEquals("c.example asks too", listOf("a.example", "c.example"), queue.challenges.value.map { it.host })
        val _ = first
    }

    @Test
    fun `a check that is passed goes at once, however long the site then takes`() {
        val asked = Asked("a.example", AsksUser(), client())
        until("shown") { queue.challenges.value.isNotEmpty() }
        val page = queue.challenges.value.single().webView
        CheckPages.say(page, "complete")
        main.idle()
        assertEquals("Nothing to tap any more", 0, queue.challenges.value.size)
        assertEquals("Still waits for the site", 1, queue.running.value.size)

        CookieManager.getInstance().setCookie("https://a.example/api", "cf_clearance=1")
        // Its pictures may never come, so it isn't told that the page finished
        shadowOf(page).webViewClient.onPageStarted(page, "https://a.example/api", null)
        until("over") { asked.result != null && CheckPages.open.isEmpty() }
        assertEquals(Result.success(200), asked.result)
        assertEquals(0, queue.running.value.size)
    }
}
