package neiro.network

import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import neiro.covers.coverAt
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import java.net.InetAddress

class StrangerTest {

    @Test
    fun `it has no cookies, and no WebView with them to pass a check`() {
        val stranger = OkHttpClient.Builder().cookieJar(mockk())
            .addInterceptor(mockk<CloudflareInterceptor>()).addInterceptor { it.proceed(it.request()) }.build()
            .asStranger()
        stranger.cookieJar shouldBe CookieJar.NO_COOKIES
        stranger.interceptors.size shouldBe 1
    }

    @Test
    fun `a check is not shown to him either, whatever he does`() = runBlocking<Unit> {
        val askers = ArrayList<AsksUser?>()
        // The mock throws once it is asked
        val stranger = OkHttpClient.Builder().followAsker().addInterceptor(mockk<CloudflareInterceptor>())
            .addInterceptor {
                askers += AsksUser.of(it.call())
                Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).message("").code(403)
                    .header("cf-mitigated", "challenge").body("Just a moment...".toResponseBody()).build()
            }.build().asStranger()
        val link = "https://neiro.invalid/cover.jpg".toHttpUrl()
        shouldThrow<HttpException> { askingUser { stranger.coverAt(link) } }.code shouldBe 403
        (askers.single() != null) shouldBe true
    }

    @Test
    fun `what is in his own network`() {
        val local = listOf(
            "127.0.0.1", "0.0.0.0", "10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.1.1", "100.64.0.1",
            "100.127.255.1", "::1", "::", "fe80::1", "fd00::1", "fc00::1", "::ffff:192.168.1.1",
        )
        val public = listOf("1.1.1.1", "100.63.0.1", "100.128.0.1", "172.32.0.1", "252.0.0.1", "2606:4700::1111")
        // Addresses alone, no name is looked up
        local.forEach { withClue(it) { isLocal(InetAddress.getByName(it)) shouldBe true } }
        public.forEach { withClue(it) { isLocal(InetAddress.getByName(it)) shouldBe false } }
    }
}
