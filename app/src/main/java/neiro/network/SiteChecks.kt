package neiro.network

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallengeQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import mihon.app.di.appGraph
import neiro.network.CloudflareChecks.of

/** What a page does about the checks of [sites]: shows them itself, or has a line at its foot say so ([isInMessage]). */
internal class InPage(val sites: Set<String>, val isInMessage: Boolean)

/** Cloudflare's checks for what is on screen, and what the user does about them. Of all that is drawn, only this knows the [queue]. */
internal class SiteChecks(private val queue: CloudflareChallengeQueue) : ViewModel() {

    /** Those that wait for the user. Collect it only in front: the queue takes who does as somebody to show them to. */
    val asked: StateFlow<List<CloudflareChallenge>> = queue.challenges

    /** All that run, also those that may pass by themselves. */
    val running: StateFlow<List<CloudflareChallenge>> = queue.running

    /** The sites whose checks he wants to see to in the dialog. */
    val verifying: StateFlow<Set<String>> = queue.verifying

    /** Of the pages on screen, for [checkDialog]. */
    val pages: StateFlow<List<InPage>> = inPages.asStateFlow()

    fun enter(page: List<InPage>) = inPages.update { it + page }

    fun exit(page: List<InPage>) = inPages.update { it - page.toSet() }

    /** The page of [sites] is left: their checks end that no other page shows. */
    fun leave(sites: Set<String>) {
        val asked = queue.challenges.value
        val elsewhere = asked.of(inPages.value.filterNot { it.isInMessage }.flatMap { it.sites })
        asked.of(sites).filter { it !in elsewhere && it.asker?.isInBackground != true }.forEach(queue::leave)
    }

    fun verify(checks: List<CloudflareChallenge>) = queue.verify(checks.map { it.host })

    /** No check of [host]'s came that could be shown. */
    fun forget(host: String) = queue.forget(host)

    fun turnDown(check: CloudflareChallenge) = queue.turnDown(check)

    private companion object {
        /** One for all: the dialog isn't in the page, and the reader lies over one. */
        val inPages = MutableStateFlow(emptyList<InPage>())
    }
}

@Composable
internal fun siteChecks(): SiteChecks {
    val context = LocalContext.current
    return viewModel { SiteChecks(context.appGraph.cloudflareChallengeQueue) }
}
