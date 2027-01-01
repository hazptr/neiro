package neiro.network

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import eu.kanade.presentation.components.AppBar
import eu.kanade.tachiyomi.ui.base.delegate.SecureActivityDelegate
import kotlinx.coroutines.delay
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Fullscreen
import neiro.look.AlertDialog
import neiro.network.CloudflareChecks.of
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.seconds

/**
 * Shows the first of the checks of Cloudflare's that wait for the user and that no page shows itself, while the app is in
 * front and unlocked: else the queue has nobody to show them to, and refuses them. Those of the background are only a
 * line at first. Always true: it stands in for Mihon's own.
 */
@Composable
fun checkDialog(): Boolean {
    val context = LocalContext.current
    var isSeen by remember { mutableStateOf(false) }
    // The one shown in full, also once the screen was turned or the app left
    var full by rememberSaveable { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(context) {
        // Its lock comes over the app a moment later
        isSeen = !isLocked(context)
        onPauseOrDispose { isSeen = false }
    }
    if (!isSeen) return true
    val queue = context.appGraph.cloudflareChallengeQueue
    val asked by queue.challenges.collectAsState()
    val verifying by queue.verifying.collectAsState()
    val pages by inPages.collectAsState()
    val inPage = pages.filterNot { it.isInMessage }.flatMap { it.sites }
    val left = asked - asked.of(inPage).toSet()
    val inMessage = left.of(pages.filter { it.isInMessage }.flatMap { it.sites })
        .union(left.filter { it.asker?.isInBackground == true })
    val check = asked.firstOrNull { it.host in verifying } ?: (left - inMessage).firstOrNull()
    (verifying - asked.map { it.host }.toSet()).forEach { host ->
        key(host) {
            LaunchedEffect(queue) {
                delay(NEXT_WITHIN)
                queue.forget(host)
            }
        }
    }
    val held = remember { HeldChecks() }
    val shown = held.with(inMessage)
    CheckMessage(
        checks = if (check == null) shown - shown.of(inPage).toSet() else emptyList(),
        onVerify = { checks ->
            held.clear()
            queue.verify(checks.map { it.host })
        },
        onClose = { checks ->
            held.clear()
            checks.forEach(queue::turnDown)
        },
    )
    if (check?.host != full) full = null
    if (check == null) return true
    key(check) {
        val widget by check.widget.collectAsState()
        CheckDialog(
            host = check.host,
            page = check.webView,
            widget = widget,
            isFull = full == check.host,
            onFull = { full = if (it) check.host else null },
            onCancel = {
                full = null
                queue.turnDown(check)
            },
        )
    }
    return true
}

private fun isLocked(context: Context) =
    SecureActivityDelegate.requireUnlock && context.appGraph.securityPreferences.useAuthenticator.get()

/** The [page] of [host], cut to its [widget] or [isFull]. */
@Composable
internal fun CheckDialog(
    host: String,
    page: View,
    widget: Rect?,
    isFull: Boolean,
    onFull: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    // Outside the dialog, whose window is smaller
    val window = LocalWindowInfo.current.containerSize
    val isLate = isLate(widget)
    if (isFull) {
        Dialog(
            onDismissRequest = { onFull(false) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            FullCheck(host, page, onClose = { onFull(false) })
        }
    } else {
        AlertDialog(
            onDismissRequest = onCancel,
            title = { CheckTitle(onFull = { onFull(true) }) },
            text = { CheckText(host, page, widget, isLate, window) },
            confirmButton = {
                TextButton(onClick = onCancel) { Text(stringResource(MR.strings.action_cancel)) }
            },
            // A tap beside the box is easily made
            properties = DialogProperties(dismissOnClickOutside = false),
        )
    }
}

@Composable
internal fun CheckTitle(onFull: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(MR.strings.cloudflare_challenge_title), Modifier.weight(1f))
    IconButton(onClick = onFull) {
        Icon(MaterialSymbols.Rounded.Fullscreen, stringResource(MR.strings.neiro_check_full))
    }
}

@Composable
internal fun CheckText(host: String, page: View, widget: Rect?, isLate: Boolean, window: IntSize) = Column(
    modifier = Modifier.verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    Text(host)
    CheckBox(page, widget, isLate, window, Modifier.align(Alignment.CenterHorizontally))
}

/** Whether the [widget] should have been found on its page by now. */
@Composable
internal fun isLate(widget: Rect?): Boolean {
    var isLate by remember { mutableStateOf(false) }
    LaunchedEffect(widget == null) {
        delay(FINDS_IT_WITHIN)
        isLate = true
    }
    return isLate
}

/** The [widget] of the [page]: room for it from the start, the top of the page if it isn't found on it. */
@Composable
internal fun CheckBox(page: View, widget: Rect?, isLate: Boolean, window: IntSize, modifier: Modifier = Modifier) {
    Box(
        modifier.clipToBounds().layout { measurable, constraints ->
            val whole = measurable.measure(Constraints.fixed(window.width, window.height))
            val size = when {
                widget != null -> IntSize(widget.width(), widget.height())
                isLate -> IntSize(constraints.maxWidth, PAGE_TOP.roundToPx())
                else -> IntSize(BOX_WIDTH.roundToPx(), BOX_HEIGHT.roundToPx())
            }
            // The box doesn't get narrower than it is: on a small screen it reaches into the dialog's edge
            layout(size.width, size.height) {
                if (widget != null || isLate) whole.place(-(widget?.left ?: 0), -(widget?.top ?: 0))
            }
        },
    ) {
        Page(page)
    }
}

@Composable
internal fun FullCheck(host: String, page: View, onClose: () -> Unit) = Surface(Modifier.fillMaxSize()) {
    Column(Modifier.navigationBarsPadding()) {
        AppBar(title = host, navigateUp = onClose, navigationIcon = MaterialSymbols.Rounded.Close)
        Page(page, Modifier.weight(1f).clipToBounds())
    }
}

@Composable
private fun Page(page: View, modifier: Modifier = Modifier) = AndroidView(
    factory = {
        // Still in the window it was in before: of the other size, or of an activity that is gone
        (page.parent as? ViewGroup)?.removeView(page)
        page
    },
    modifier = modifier,
)

/** How long a site is remembered whose check ended with what needed it. */
internal val NEXT_WITHIN = 5.seconds
private val FINDS_IT_WITHIN = 2.seconds
private val BOX_WIDTH = 300.dp
private val BOX_HEIGHT = 65.dp
private val PAGE_TOP = 240.dp
