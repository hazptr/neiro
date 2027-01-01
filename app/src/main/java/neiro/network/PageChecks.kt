package neiro.network

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import mihon.app.di.appGraph
import neiro.look.LOW_PAGE
import neiro.look.LocalTabSeen
import neiro.network.CloudflareChecks.of
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.seconds

/** The checks of a page's sites: those that wait for the user, and all that run. */
internal class PageChecks(val asked: List<CloudflareChallenge>, val running: List<CloudflareChallenge>)

/** What a page does about the checks of [sites]: shows them itself, or has a line at its foot say so ([isInMessage]). */
internal class InPage(val sites: Set<String>, val isInMessage: Boolean)

/** Of the pages on screen, for [checkDialog]. */
internal val inPages = MutableStateFlow(emptyList<InPage>())

/**
 * The page shows the checks of the sites it has [shown] itself, and those of its other [sites] get no dialog, nor do any
 * while its tab is out of sight. Once it is left, those of all of them end that no other page shows.
 */
@Composable
internal fun pageChecks(shown: Set<String>, sites: Set<String> = shown): PageChecks {
    val queue = LocalContext.current.appGraph.cloudflareChallengeQueue
    val activity = LocalActivity.current
    val latestSites by rememberUpdatedState(sites)
    // First, as the last one goes first: by then the page has let go of its sites
    DisposableEffect(queue) {
        onDispose {
            // When the screen turns, the page goes on with its check
            if (activity?.isChangingConfigurations != true) {
                val asked = queue.challenges.value
                val elsewhere = asked.of(inPages.value.filterNot { it.isInMessage }.flatMap { it.sites })
                asked.of(latestSites).filter { it !in elsewhere && it.asker?.isInBackground != true }
                    .forEach(queue::leave)
            }
        }
    }
    val inSight = if (LocalTabSeen.current) shown else emptySet()
    DisposableEffect(inSight, sites) {
        val here = listOf(InPage(inSight, isInMessage = false), InPage(sites - inSight, isInMessage = true))
        inPages.update { it + here }
        onDispose { inPages.update { it - here.toSet() } }
    }
    // Only in front: the queue takes who collects them as somebody to show them to
    val asked by queue.challenges.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val running by queue.running.collectAsState()
    return PageChecks(asked.of(shown), running.of(shown))
}

/** What [page] loads may ask the user while this is on the screen, also on a tab out of sight. */
@Composable
fun AskingHere(page: AskingPage) {
    val activity = LocalActivity.current
    DisposableEffect(page) {
        page.isLeft = false
        onDispose { page.isLeft = activity?.isChangingConfigurations != true }
    }
}

/** Cloudflare's checkbox. */
@Composable
internal fun Checkbox(check: CloudflareChallenge) {
    val widget by check.widget.collectAsState()
    CheckBox(check.webView, widget, isLate(widget), LocalWindowInfo.current.containerSize)
}

/**
 * Under a loading sign that is [at] a share of the page's height: most checks pass by themselves, so only a slow one
 * can be looked at. [ground] is for words that lie on something.
 */
@Composable
internal fun SilentCheck(check: CloudflareChallenge, at: Float, ground: Modifier = Modifier) {
    val queue = LocalContext.current.appGraph.cloudflareChallengeQueue
    var isSlow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW)
        isSlow = true
    }
    SilentCheck(isSlow, onShow = check::show, onCancel = { queue.turnDown(check) }, at, ground)
}

@Composable
internal fun SilentCheck(
    isSlow: Boolean,
    onShow: () -> Unit,
    onCancel: () -> Unit,
    at: Float,
    ground: Modifier = Modifier,
) {
    val isCentred = at == 0.5f
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(if (isCentred) Alignment.TopCenter else Alignment.TopStart)
                .offset(y = maxHeight * at + if (maxHeight < LOW_PAGE) 24.dp else 48.dp)
                .padding(horizontal = 20.dp)
                .then(ground),
            horizontalAlignment = if (isCentred) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                text = stringResource(MR.strings.neiro_check_running),
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (isSlow) {
                Row(Modifier.offset(x = if (isCentred) 0.dp else (-12).dp).padding(top = 4.dp)) {
                    TextButton(onClick = onShow) { Text(stringResource(MR.strings.neiro_check_show)) }
                    TextButton(onClick = onCancel) { Text(stringResource(MR.strings.action_cancel)) }
                }
            }
        }
    }
}

private val SLOW = 5.seconds
