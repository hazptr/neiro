package neiro.network

import android.app.Activity
import android.os.Build
import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import neiro.messages.footUnderOthers
import neiro.messages.messagesOverThis
import neiro.ui.ComesAndGoes
import neiro.ui.Toast
import neiro.ui.toastPlace
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.milliseconds

/**
 * The checks the message is about: one that only ended with what needed it, like a cover that scrolled away, stays for a
 * moment, as the site's next one brings it back.
 */
@Stable
internal class HeldChecks {
    private var last by mutableStateOf(emptyList<CloudflareChallenge>())

    @Composable
    fun with(checks: Set<CloudflareChallenge>): List<CloudflareChallenge> {
        val hosts = checks.map { it.host }
        val over = last.filter { it.host !in hosts && !it.isSettled }
        val now = checks + over
        LaunchedEffect(now) { last = now.toList() }
        over.forEach { check ->
            key(check) {
                LaunchedEffect(check) {
                    delay(NEXT_WITHIN)
                    last -= check
                }
            }
        }
        return now.toList()
    }

    /** The user has answered the message. */
    fun clear() {
        last = emptyList()
    }
}

/** One message at the foot of any page for all the [checks] no page shows itself. */
@Composable
internal fun CheckMessage(
    checks: List<CloudflareChallenge>,
    onVerify: (List<CloudflareChallenge>) -> Unit,
    onClose: (List<CloudflareChallenge>) -> Unit,
) {
    val activity = LocalActivity.current
    val latestOnVerify by rememberUpdatedState(onVerify)
    val waited = checks.filter { it.asker?.isInBackground != true }
    LaunchedEffect(waited, activity) {
        while (waited.isNotEmpty() && activity != null) {
            // The message can't be reached under a sheet or a dialog, like the one while the next chapter loads
            if (isCovered(activity)) latestOnVerify(waited)
            delay(LOOKS_EVERY)
        }
    }
    val hosts = checks.map { it.host }.toSet()
    val isSeen = if (activity is ReaderActivity) isSeenInReader(activity, hosts) else hosts.isNotEmpty()
    // Also on its way out
    var said by remember { mutableStateOf(hosts) }
    if (hosts.isNotEmpty()) said = hosts
    CheckMessage(
        hosts = said,
        isThere = isSeen,
        onVerify = { onVerify(checks) },
        onClose = { onClose(checks) },
        // Over a page of a chapter it covers no more than it has to
        isWide = activity !is ReaderActivity,
    )
}

/** Over what other messages stand on, and over those that go by themselves. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CheckMessage(
    hosts: Set<String>,
    isThere: Boolean,
    onVerify: () -> Unit,
    onClose: () -> Unit,
    isWide: Boolean,
) {
    val activity = LocalActivity.current
    val bar = WindowInsets.navigationBarsIgnoringVisibility
    val keyboard = WindowInsets.ime
    Box(Modifier.fillMaxSize()) {
        ComesAndGoes(
            message = Unit.takeIf { isThere },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset {
                    val foot = maxOf(footUnderOthers(activity), bar.getBottom(this), keyboard.getBottom(this))
                    IntOffset(0, -foot)
                }
                .then(messagesOverThis(isThere, isOverOthers = true)),
        ) {
            Toast(
                message = AnnotatedString(
                    hosts.singleOrNull()?.let { stringResource(MR.strings.neiro_check_message, it) }
                        ?: pluralStringResource(MR.plurals.neiro_check_sites, hosts.size, hosts.size),
                ),
                modifier = Modifier.toastPlace().semantics { liveRegion = LiveRegionMode.Polite },
                action = stringResource(MR.strings.neiro_check_verify),
                onAction = onVerify,
                onClose = onClose,
                isWide = isWide,
            )
        }
    }
}

/** Over the art it goes after a while, and is there again with the menu. */
@Composable
private fun isSeenInReader(reader: ReaderActivity, hosts: Set<String>): Boolean {
    val menu = remember(reader) { reader.viewModel.state.map { it.menuVisible }.distinctUntilChanged() }
    val isMenuOpen by menu.collectAsState(initial = false)
    var seen by remember { mutableStateOf(emptySet<String>()) }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(hosts) {
        delay(
            accessibility?.calculateRecommendedTimeoutMillis(
                IN_READER_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: IN_READER_MS,
        )
        seen = hosts
    }
    return if (isMenuOpen) hosts.isNotEmpty() else (hosts - seen).isNotEmpty()
}

/** Whether a dialog or a sheet that takes the touches lies over [activity]'s page. Before Android 10 there is no telling. */
private fun isCovered(activity: Activity): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    return !activity.window.decorView.hasWindowFocus() &&
        WindowInspector.getGlobalWindowViews().any {
            it.hasWindowFocus() && (it.layoutParams as? LayoutParams)?.type == LayoutParams.TYPE_APPLICATION
        }
}

private val LOOKS_EVERY = 500.milliseconds
private const val IN_READER_MS = 10_000L
