package eu.kanade.tachiyomi.network.interceptor

import android.graphics.Rect
import android.webkit.WebView
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import neiro.network.AsksUser

/**
 * Cloudflare challenges waiting for the user, who is shown the first one.
 */
@Inject
@SingleIn(AppScope::class)
class CloudflareChallengeQueue(
    private val preferences: NetworkPreferences,
) {

    private val _challenges = MutableStateFlow(emptyList<CloudflareChallenge>())
    val challenges: StateFlow<List<CloudflareChallenge>> = _challenges.asStateFlow()

    /**
     * Returns false if the user turned it off or the app isn't in the foreground to show it.
     */
    fun add(challenge: CloudflareChallenge): Boolean {
        if (!canAsk(challenge.asker)) return false
        if (!preferences.showCloudflareChallenges.get() || _challenges.subscriptionCount.value == 0) return false
        _challenges.update { it + challenge }
        return true
    }

    /** Whether a check would be shown to the user for [asker]. */
    fun canAsk(asker: AsksUser?): Boolean = asker != null && !asker.isTurnedDown &&
        preferences.showCloudflareChallenges.get() && _challenges.subscriptionCount.value > 0

    /** The user doesn't want [challenge], nor what else the same waits for. */
    fun turnDown(challenge: CloudflareChallenge) {
        challenge.asker?.turnDown()
        challenges.value.filter { it.asker === challenge.asker }.forEach { it.cancel() }
    }

    fun remove(challenge: CloudflareChallenge) = _challenges.update { it - challenge }
}

class CloudflareChallenge(
    val host: String,
    val webView: WebView,
    val asker: AsksUser?,
    val cancel: () -> Unit,
) {
    /** Where the captcha is in [webView], null until known. */
    val widget = MutableStateFlow<Rect?>(null)
}
