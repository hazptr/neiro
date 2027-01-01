package eu.kanade.tachiyomi.network.interceptor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import logcat.LogPriority
import neiro.network.AsksUser
import neiro.network.CheckLock
import neiro.network.awaitUser
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.seconds

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    private val challengeQueue: CloudflareChallengeQueue,
    scope: CoroutineScope,
    defaultUserAgentProvider: () -> String,
) : WebViewInterceptor(context, scope, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)

    // Requests to a host share its lock while a challenge is solved under it alone, so concurrent requests wait for
    // one WebView instead of each opening their own
    private val hostLocks = ConcurrentHashMap<String, CheckLock>()

    // How often the user cancelled a host's challenge
    private val hostCancels = ConcurrentHashMap<String, Int>()

    private val listenerScript = """
        addEventListener("message", ({data}) => {
            if (data?.source === "cloudflare-challenge") {
                mihon?.postMessage(data.event);
            }
        })
    """.trimIndent()

    // Only for an isolated world: Cloudflare fails a challenge whose page is queried for the widget from its own world
    private val widgetScript = """
        addEventListener("message", ({data}) => {
            if (data?.source !== "cloudflare-challenge" || data.event !== "interactiveBegin") return;
            setInterval(() => {
                const widget = document.querySelector("input[name=cf-turnstile-response]")?.parentElement;
                if (!widget) return;
                widget.scrollIntoView({block: "center"});
                const {x, y, width, height} = widget.getBoundingClientRect();
                // The WebView can show the page shifted within its layout
                const left = x - visualViewport.offsetLeft;
                const top = y - visualViewport.offsetTop;
                const rect = [left, top, left + Math.min(width, 300), top + height];
                mihon.postMessage(rect.map(edge => Math.round(edge * devicePixelRatio)).join());
            }, 200);
        })
    """.trimIndent()

    override fun shouldIntercept(response: Response): Boolean {
        // Check if Cloudflare anti-bot is on
        // Checking the cf-mitigated header is the official way to detect a Cloudflare challenge:
        // https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
        return response.header("cf-mitigated") == "challenge" && response.header("Server") in SERVER_CHECK
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val lock = hostLocks.computeIfAbsent(request.url.host) { CheckLock() }
        val cancels = hostCancels[request.url.host]

        val (response, clearance) = lock.shared(chain.call()) {
            val response = chain.proceed(request)
            if (!shouldIntercept(response)) return response
            response to clearance(request.url)
        }

        lock.alone(chain.call(), onCanceled = response::close) {
            // Another request may have solved the challenge while this one waited
            if (isCleared(request.url, clearance)) {
                response.close()
            } else {
                // The user was asked while this one waited, don't ask again
                if (hostCancels[request.url.host] != cancels) {
                    response.close()
                    throw bypassFailure(CloudflareBypassException())
                }
                if (!prepareWebView()) return response
                solve(chain.call(), request, response, clearance, lock.Wanted(chain.call()))
            }
        }

        return chain.proceed(request).also {
            // Passing it doesn't help, so the next ones don't ask for that
            if (shouldIntercept(it)) challengeQueue.turnDown(AsksUser.of(chain.call()), request.url.host)
        }
    }

    override fun intercept(chain: Interceptor.Chain, request: Request, response: Response): Response {
        solve(chain.call(), request, response, clearance(request.url)) { !chain.call().isCanceled() }
        return chain.proceed(request)
    }

    private fun clearance(url: HttpUrl): String? {
        return cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }?.value
    }

    private fun isCleared(url: HttpUrl, previousClearance: String?): Boolean {
        val clearance = clearance(url)
        return !clearance.isNullOrBlank() && clearance != previousClearance
    }

    private fun solve(
        call: Call,
        request: Request,
        response: Response,
        clearance: String?,
        isWanted: () -> Boolean,
    ) {
        try {
            response.close()
            cookieManager.remove(request.url, COOKIE_NAMES, 0)
            resolveWithWebView(call, request, clearance, isWanted)
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw bypassFailure(e)
        } catch (e: Exception) {
            throw IOException(e)
        }
    }

    private fun bypassFailure(cause: CloudflareBypassException): IOException {
        return IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure), cause)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveWithWebView(
        call: Call,
        originalRequest: Request,
        originalClearance: String?,
        isWanted: () -> Boolean,
    ) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null
        var challenge: CloudflareChallenge? = null
        var isShown = false
        var isLeft = false
        var listenerScriptHandler: ScriptHandler? = null
        val useIsolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)

        var challengeFound = false
        var cloudflareBypassed = false
        var challengeFailed = false
        var isRenderProcessGone = false

        val origRequestUrl = originalRequest.url.toString()
        // A WebView can only load a page with GET, and loading the url of another method usually reaches an
        // endpoint that answers GET without a challenge to solve. The clearance covers the whole site, so it's
        // earned on the site's root page instead.
        val challengeUrl = if (originalRequest.method == "GET") {
            origRequestUrl
        } else {
            originalRequest.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
        val headers = originalRequest.headers.toWebViewHeaders()

        executor.execute {
            webview = createWebView(originalRequest)
            val host = originalRequest.url.host
            val running = CloudflareChallenge(
                host = host,
                webView = webview,
                asker = AsksUser.of(call),
                show = {
                    // Without a world of its own the check isn't found on the page, and would only fail
                    val canShow = useIsolatedWorld && latch.count > 0 && isWanted()
                    if (canShow && challengeQueue.add(it)) isShown = true
                },
                leave = {
                    isLeft = true
                    latch.countDown()
                },
                cancel = {
                    hostCancels.merge(host, 1, Int::plus)
                    latch.countDown()
                },
            )
            challenge = running
            challengeQueue.start(running)

            fun onChallengeEvent(event: String) {
                when (event) {
                    // The challenge cannot be solved non-interactively, leave it to the user or abort.
                    "interactiveBegin" -> {
                        running.show()
                        if (!isShown) latch.countDown()
                    }
                    // Nothing left for the user to do, but the site still has to answer
                    "complete" -> challengeQueue.answered(running)
                    "fail" -> {
                        challengeFailed = true
                        latch.countDown()
                    }
                    else -> {
                        val edges = event.split(',').mapNotNull { it.toIntOrNull() }
                        if (edges.size == 4 && edges[0] < edges[2] && edges[1] < edges[3]) {
                            running.widget.value = Rect(edges[0], edges[1], edges[2], edges[3])
                        }
                    }
                }
            }

            if (useIsolatedWorld) {
                // An isolated world keeps the bridge out of the page's reach
                val world = WebViewCompat.getExecutionWorld(webview, "mihon")
                val origins = setOf(originalRequest.url.origin())
                WebViewCompat.addWebMessageListener(webview, "mihon", origins, world) { _, message, _, isMainFrame, _ ->
                    if (isMainFrame) message.data?.let(::onChallengeEvent)
                }
                listenerScriptHandler = WebViewCompat.addJavaScriptOnEvent(
                    webview,
                    listenerScript + "\n" + widgetScript,
                    WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
                    origins,
                    world,
                )
            } else {
                webview.addJavascriptInterface(
                    object {
                        @Suppress("unused")
                        @JavascriptInterface
                        fun postMessage(event: String) = executor.execute { onChallengeEvent(event) }
                    },
                    "mihon",
                )
            }

            webview.webViewClient = object : WebViewClient() {
                private fun finishIfCleared() {
                    if (!challengeFailed && isCleared(originalRequest.url, originalClearance)) {
                        cloudflareBypassed = true
                        latch.countDown()
                    }
                }

                // The site shows in place of the challenge from here, and may take long to finish
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = finishIfCleared()

                override fun onPageFinished(view: WebView, url: String) {
                    finishIfCleared()

                    if (url == challengeUrl) {
                        if (!challengeFound) {
                            // The first request didn't return the challenge, abort.
                            latch.countDown()
                        } else if (!useIsolatedWorld) {
                            view.evaluateJavascript(listenerScript, null)
                        }
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true) {
                        if (errorResponse?.responseHeaders["cf-mitigated"] == "challenge") {
                            // Found the Cloudflare challenge page.
                            challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found, or it's passed and this is the site's own answer.
                            cloudflareBypassed =
                                !challengeFailed && isCleared(originalRequest.url, originalClearance)
                            latch.countDown()
                        }
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // Not handling it kills the app, failing the bypass is enough
                    logcat(LogPriority.ERROR) {
                        "WebView renderer gone during Cloudflare bypass: crashed=${detail.didCrash()}, " +
                            "priority=${detail.rendererPriorityAtExit()}, url=$origRequestUrl"
                    }
                    isRenderProcessGone = true
                    latch.countDown()
                    return true
                }
            }

            webview.loadUrl(challengeUrl, headers)
        }

        latch.awaitUser(call, within = 30.seconds, isWanted)
        challenge?.takeIf { isShown }?.let {
            latch.awaitUser(call, isWanted = isWanted)
            // Neither those that wait nor the next ones ask at once again, unless he only left
            if (!cloudflareBypassed && !isLeft && isWanted()) {
                // Behind another it wasn't seen
                if (it.asker?.isInBackground == true || challengeQueue.challenges.value.firstOrNull() === it) {
                    challengeQueue.turnDown(it.asker, it.host, isAnswered = latch.count == 0L)
                }
                val _ = hostCancels.merge(it.host, 1, Int::plus)
            }
        }

        executor.execute {
            if (cloudflareBypassed) challenge?.let(challengeQueue::answered)
            challenge?.let(challengeQueue::remove)

            // Only destroy can be called on a WebView whose renderer is gone
            if (!isShown && !cloudflareBypassed && !isRenderProcessGone && webview?.isOutdated() == true) {
                // Prompt user to update WebView if it seems too outdated
                context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
            }

            webview?.run {
                if (!isRenderProcessGone) {
                    if (useIsolatedWorld) {
                        WebViewCompat.removeWebMessageListener(
                            this,
                            WebViewCompat.getExecutionWorld(this, "mihon"),
                            "mihon",
                        )
                    } else {
                        removeJavascriptInterface("mihon")
                    }
                    listenerScriptHandler?.remove()
                    stopLoading()
                }
                (parent as? ViewGroup)?.removeView(this)
                destroy()
            }
        }

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed) {
            // A clearance from a failed challenge would only be rejected again
            cookieManager.remove(originalRequest.url, COOKIE_NAMES, 0)
            throw CloudflareBypassException()
        }
    }
}

// An origin rule without a port only matches the scheme's default one
private fun HttpUrl.origin(): String {
    return if (port == HttpUrl.defaultPort(scheme)) "$scheme://$host" else "$scheme://$host:$port"
}

private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

private class CloudflareBypassException : Exception()
