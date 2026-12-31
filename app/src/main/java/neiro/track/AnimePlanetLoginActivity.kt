package neiro.track

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import eu.kanade.presentation.webview.WebViewScreenContent
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.openInBrowser
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.app.di.appGraph
import neiro.network.CheckNeeded
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR

/**
 * Anime-Planet's own login page, which carries a Cloudflare check the app can't answer itself, or while only such a check
 * is in the way its first page. Its own activity, as Mihon's WebView has, so turning the phone doesn't reload the page
 * halfway through a login.
 */
class AnimePlanetLoginActivity : BaseActivity() {

    init {
        registerSecureActivity(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!WebViewUtil.supportsWebView(this)) {
            toast(MR.strings.information_webview_required, Toast.LENGTH_LONG)
            finish()
            return
        }
        setComposeContent {
            AnimePlanetLoginScreen(onDone = ::finish)
        }
    }

    companion object {
        fun newIntent(context: Context) = Intent(context, AnimePlanetLoginActivity::class.java)
    }
}

/**
 * The WebView shares the app's cookies and user agent, so the session and the Cloudflare clearance it ends with serve
 * the tracker's own requests too. While the site's session cookies are there, each page checks whether they are
 * signed in, and the screen closes once they are.
 */
@Composable
private fun AnimePlanetLoginScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val graph = remember { context.appGraph }
    val tracker = remember { graph.trackerManager.animePlanet }
    val network = remember { graph.networkHelper }
    val siteUrl = remember { AnimePlanetApi.BASE_URL.toHttpUrl() }
    val signIn = remember { SignInCheck() }
    // One who is logged in only has the check to pass, and that on the page the app asks for
    val url = remember { if (tracker.needsCheck) AnimePlanetApi.BASE_URL else LOGIN_URL }

    fun hasSession() = network.cookieJar.get(siteUrl).any { it.name in LOGIN_COOKIES }

    fun checkSignedIn() {
        if (signIn.running) {
            // A page loaded while a check was out: check again once it's done
            signIn.again = true
            return
        }
        signIn.running = true
        scope.launch {
            try {
                do {
                    signIn.again = false
                    try {
                        tracker.signIn()
                        context.toast(MR.strings.login_success)
                        onDone()
                        return@launch
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: AnimePlanetApi.SignedOut) {
                        // Not signed in yet
                    } catch (_: CheckNeeded) {
                        // Not passed yet
                    } catch (e: Exception) {
                        logcat(LogPriority.WARN, e) { "Anime-Planet sign in check failed" }
                        context.toast(e.message)
                    }
                } while (signIn.again)
            } finally {
                signIn.running = false
            }
        }
    }

    // A session the WebView still holds from before needs no new login
    LaunchedEffect(Unit) {
        if (hasSession()) checkSignedIn()
    }

    WebViewScreenContent(
        onNavigateUp = onDone,
        initialTitle = tracker.name,
        url = url,
        defaultUserAgentProvider = network::defaultUserAgentProvider,
        onShare = { context.startActivity(it.toUri().toShareIntent(context, type = "text/plain")) },
        onOpenInBrowser = { context.openInBrowser(it, forceDefaultBrowser = true) },
        onClearCookies = { url -> url.toHttpUrlOrNull()?.let { network.cookieJar.remove(it) } },
        onUrlChange = { if (hasSession()) checkSignedIn() },
    )
}

private class SignInCheck {
    var running = false
    var again = false
}

private const val LOGIN_URL = "${AnimePlanetApi.BASE_URL}/login"

// The cookies of a session on the site, signed in or not
private val LOGIN_COOKIES = setOf("ap", "REMEMBERME")
