package neiro.flows

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.JavaScriptExecutionWorld
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.mockk.every
import io.mockk.mockk
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowWebView
import kotlin.time.Duration.Companion.minutes

/**
 * The WebViews of the app's own tries at a check of Cloudflare's: one that wants a tap, in a box 300 by 65 on the page.
 * Only [pass] gives it. For a flow with [CheckPage], [WorldsOfPages] and [WebViewParts].
 */
internal object CheckPages {
    val opened = ArrayList<WebView>()
    val listeners = HashMap<WebView, WebViewCompat.WebMessageListener>()

    /** Those not thrown away. */
    val open get() = opened.filterNot { shadowOf(it).wasDestroyCalled() }

    /** Threads of requests that wait for the user, or for one that does. */
    val waiting: Int
        get() = if (!isOn) {
            0
        } else {
            Thread.getAllStackTraces().count { (thread, calls) ->
                thread.name.startsWith("OkHttp") && calls.any { it.methodName.substringBefore('-') in WAITS }
            }
        }

    @Volatile
    private var isOn = false

    /** This phone has WebViews. */
    fun install(app: Application) {
        isOn = true
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_WEBVIEW, true)
    }

    /** The user taps the box: the site gives its cookie and shows its page. */
    fun pass() {
        val page = open.single()
        val url = shadowOf(page).lastLoadedUrl
        CookieManager.getInstance().setCookie(url, "cf_clearance=${opened.size}")
        shadowOf(page).webViewClient.onPageFinished(page, url)
    }

    /** Lets time go by until none waits any more. They look at it a few times a second of the real one. */
    fun giveUp(clock: AppClock) {
        var minutes = 0
        while (waiting > 0 && minutes++ < 20) {
            clock.pass(1.minutes)
            Thread.sleep(300)
        }
    }

    fun say(page: WebView, event: String) =
        listeners[page]!!.onPostMessage(page, WebMessageCompat(event), Uri.EMPTY, true, mockk())

    private val WAITS = setOf("awaitUser", "awaitTurn")
}

@Implements(WebView::class)
class CheckPage : ShadowWebView() {
    @RealObject
    private lateinit var page: WebView

    @Implementation
    override fun loadUrl(url: String, headers: MutableMap<String, String>) {
        super.loadUrl(url, headers)
        CheckPages.opened += page
        val main = Handler(Looper.getMainLooper())
        main.post {
            val request = mockk<WebResourceRequest> { every { isForMainFrame } returns true }
            val answer = mockk<WebResourceResponse> {
                every { responseHeaders } returns mapOf("cf-mitigated" to "challenge")
            }
            webViewClient.onReceivedHttpError(page, request, answer)
            webViewClient.onPageFinished(page, url)
            CheckPages.say(page, "interactiveBegin")
        }
        main.postDelayed({ if (page in CheckPages.open) CheckPages.say(page, "40,600,640,730") }, 200)
    }
}

@Implements(WebViewFeature::class, isInAndroidSdk = false)
class WebViewParts {
    companion object {
        @Implementation
        @JvmStatic
        fun isFeatureSupported(feature: String) = feature == WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD
    }
}

@Implements(WebViewCompat::class, isInAndroidSdk = false)
@Suppress("UnusedParameter")
class WorldsOfPages {
    companion object {
        @Implementation
        @JvmStatic
        fun getExecutionWorld(page: WebView, name: String) = JavaScriptExecutionWorld(name, page)

        @Implementation
        @JvmStatic
        fun addWebMessageListener(
            page: WebView,
            name: String,
            origins: Set<String>,
            world: JavaScriptExecutionWorld,
            listener: WebViewCompat.WebMessageListener,
        ) {
            CheckPages.listeners[page] = listener
        }

        @Implementation
        @JvmStatic
        fun removeWebMessageListener(page: WebView, world: JavaScriptExecutionWorld, name: String) {
            val _ = CheckPages.listeners.remove(page)
        }

        @Implementation
        @JvmStatic
        fun addJavaScriptOnEvent(
            page: WebView,
            script: String,
            event: Int,
            origins: Set<String>,
            world: JavaScriptExecutionWorld,
        ) = ScriptHandler {}
    }
}
