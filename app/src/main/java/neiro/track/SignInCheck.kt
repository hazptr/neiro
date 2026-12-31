package neiro.track

import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import neiro.network.CheckNeeded
import tachiyomi.core.common.util.system.logcat

/** Tries whether the user is signed in to Anime-Planet by now, as he goes through its pages in a WebView. */
internal class SignInCheck(private val signIn: suspend () -> Unit) {
    private var isRunning = false
    private var isWantedAgain = false

    /** Whether the page he sees is the site's own and has him signed in: there is no check, for the WebView. */
    private var isSignedInPage = false

    /**
     * Another page opens, or it is there with its [html]. Returns whether he is signed in; what is in the way otherwise is
     * [told], a check only once he can't do anything about it.
     */
    suspend fun onPage(html: String? = null, told: (Exception) -> Unit): Boolean {
        isSignedInPage = html != null && AnimePlanetApi.isSignedInPage(html)
        // A page loaded while one is out: again once that is done
        isWantedAgain = true
        if (isRunning) return false
        isRunning = true
        try {
            while (isWantedAgain) {
                isWantedAgain = false
                try {
                    signIn()
                    return true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: AnimePlanetApi.SignedOut) {
                    // Not signed in yet
                } catch (e: CheckNeeded) {
                    // Else he hasn't passed it yet, or that was asked before he did
                    if (isSignedInPage && !isWantedAgain) told(e)
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "Anime-Planet sign in check failed" }
                    told(e)
                }
            }
            return false
        } finally {
            isRunning = false
        }
    }
}
