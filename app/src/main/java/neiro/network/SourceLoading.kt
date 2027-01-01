package neiro.network

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import eu.kanade.tachiyomi.source.Source
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Public
import neiro.look.lookLoadingAt
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen

/** A source's page with nothing on it yet: loading, or the Cloudflare check that its site holds it up with. */
@Composable
fun SourceLoading(source: Source?, onWebViewClick: () -> Unit, modifier: Modifier = Modifier) {
    val checks = pageChecks(remember(source) { setOfNotNull(CloudflareChecks.siteOf(source)) })
    val asked = checks.asked.firstOrNull()
    if (asked != null) {
        key(asked) { AskedCheck(asked, onWebViewClick, modifier) }
    } else {
        Box(modifier) {
            LoadingScreen()
            checks.running.firstOrNull()?.let { key(it) { SilentCheck(it, lookLoadingAt()) } }
        }
    }
}

@Composable
private fun AskedCheck(check: CloudflareChallenge, onWebViewClick: () -> Unit, modifier: Modifier) {
    val queue = LocalContext.current.appGraph.cloudflareChallengeQueue
    EmptyScreen(
        message = stringResource(MR.strings.neiro_check_message, check.host),
        modifier = modifier,
        actions = listOf(
            EmptyScreenAction(MR.strings.action_cancel, MaterialSymbols.Rounded.Close) { queue.turnDown(check) },
            EmptyScreenAction(MR.strings.action_open_in_web_view, MaterialSymbols.Rounded.Public) {
                queue.turnDown(check)
                onWebViewClick()
            },
        ),
    ) {
        Checkbox(check)
    }
}
