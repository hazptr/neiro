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
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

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

    /** Every check that runs, also those Cloudflare may pass by itself. */
    private val _running = MutableStateFlow(emptyList<CloudflareChallenge>())
    val running: StateFlow<List<CloudflareChallenge>> = _running.asStateFlow()

    /** The sites whose checks the user wants to see to in the dialog, one after the other. */
    private val _verifying = MutableStateFlow(emptySet<String>())
    val verifying: StateFlow<Set<String>> = _verifying.asStateFlow()

    /** Until when a site asks for nothing in the background. */
    private val resting = ConcurrentHashMap<String, TimeMark>()

    /**
     * Returns false if the user turned it off or the app isn't in the foreground to show it.
     */
    fun add(challenge: CloudflareChallenge): Boolean {
        if (challenge.asker?.mayAsk != true) return false
        if (challenge.asker.isInBackground &&
            resting[challenge.host]?.hasNotPassedNow() == true
        ) {
            return false
        }
        if (!preferences.showCloudflareChallenges.get() || _challenges.subscriptionCount.value == 0) return false
        _challenges.update { if (challenge in it) it else it + challenge }
        return true
    }

    fun start(challenge: CloudflareChallenge) {
        if (preferences.showCloudflareChallenges.get()) _running.update { it + challenge }
    }

    fun verify(hosts: Collection<String>) = _verifying.update { it + hosts }

    /** No check of [host]'s came that could be shown. */
    fun forget(host: String) = _verifying.update { it - host }

    /** Whether a check would be shown to the user for [asker]. */
    fun canAsk(asker: AsksUser?): Boolean = asker?.mayAsk == true && !asker.isInBackground &&
        preferences.showCloudflareChallenges.get() && _challenges.subscriptionCount.value > 0

    /** The user doesn't want [challenge], nor what else the same waits for. */
    fun turnDown(challenge: CloudflareChallenge) {
        turnDown(challenge.asker, challenge.host)
        if (challenge.asker == null || challenge.asker.isInBackground) return challenge.cancel()
        running.value.filter { it.asker === challenge.asker }.forEach {
            settle(it)
            it.cancel()
        }
    }

    /** The user left the page that shows [challenge]. What else waits for it asks for itself. */
    fun leave(challenge: CloudflareChallenge) {
        settle(challenge)
        challenge.leave()
        // The request is slower to end it, and it would show elsewhere meanwhile
        remove(challenge)
    }

    /** What was shown of [host] to [asker] wasn't passed, or didn't help. He may not have seen one he left unanswered. */
    fun turnDown(asker: AsksUser?, host: String, isAnswered: Boolean = true) {
        asker?.turnDown()
        running.value.filter { it.asker === asker && it.host == host }.forEach(::settle)
        if (asker?.isInBackground == true) {
            resting[host] = TimeSource.Monotonic.markNow() + if (isAnswered) REST else UNANSWERED_REST
        }
    }

    /** It no longer waits for the user, but goes on. */
    fun answered(challenge: CloudflareChallenge) {
        settle(challenge)
        _challenges.update { it - challenge }
    }

    fun remove(challenge: CloudflareChallenge) {
        _running.update { it - challenge }
        _challenges.update { it - challenge }
    }

    private fun settle(challenge: CloudflareChallenge) {
        challenge.isSettled = true
        forget(challenge.host)
    }

    private companion object {
        val REST = 15.minutes
        val UNANSWERED_REST = 3.minutes
    }
}

class CloudflareChallenge(
    val host: String,
    val webView: WebView,
    val asker: AsksUser?,
    private val show: (CloudflareChallenge) -> Unit = {},
    val leave: () -> Unit = {},
    val cancel: () -> Unit,
) {
    /** Has the user look at it, which gives it more time. */
    fun show() = show(this)

    /** Passed, turned down or left: the user is done with it. Else it only ended with what needed it. */
    @Volatile
    var isSettled = false
        internal set

    /** Where the captcha is in [webView], null until known. */
    val widget = MutableStateFlow<Rect?>(null)
}
