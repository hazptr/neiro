package neiro.network

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderThemedContent
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import eu.kanade.tachiyomi.util.system.readerBackgroundColor
import kotlinx.coroutines.flow.MutableStateFlow
import mihon.app.di.appGraph
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/**
 * Where the page goes, the Cloudflare check that it or the whole chapter ([isOpening]) waits for. One for a page
 * further on leaves the page that is read alone: it gets the line at the foot ([CheckMessage]).
 */
@Composable
fun ReaderCheck(state: ReaderViewModel.State, isOpening: Boolean, onWebViewClick: () -> Unit) {
    val page = state.currentChapter?.pages?.getOrNull(state.currentPage - 1)
    val status by remember(page) { page?.statusFlow ?: MutableStateFlow(null) }.collectAsState()
    val isWaiting = isOpening ||
        status == Page.State.Queue || status == Page.State.LoadPage || status is Page.State.DownloadImage

    // Images often have a host of their own; it is known once the page is
    val sites = remember(state.source, page, status) {
        setOfNotNull(CloudflareChecks.siteOf(state.source), page?.imageUrl?.toHttpUrlOrNull()?.host)
    }
    val checks = pageChecks(shown = if (isWaiting) sites else emptySet(), sites = sites)
    val asked = checks.asked.firstOrNull()

    val running = checks.running.firstOrNull() ?: return

    val context = LocalContext.current
    ReaderThemedContent(remember(context) { context.createReaderThemeContext() }) {
        val theme by context.appGraph.readerPreferences.readerTheme.collectAsState()
        val background = Color(context.readerBackgroundColor(ReaderPreferences.ReaderTheme.fromValue(theme)))
        if (asked != null) {
            key(asked) {
                ReaderCheckPanel(background, onCancel = { checks.onTurnDown(asked) }, onWebViewClick) {
                    Checkbox(asked)
                }
            }
        } else {
            key(running) { SilentCheck(running, { checks.onTurnDown(running) }, at = 0.5f, readerGround(background)) }
        }
    }
}

/** Under the words on a page of a chapter. */
@Composable
internal fun readerGround(background: Color): Modifier =
    Modifier.background(background, MaterialTheme.shapes.extraLarge).padding(horizontal = 12.dp, vertical = 8.dp)

/** The [checkbox] on a page of a chapter, over its loading sign. */
@Composable
internal fun ReaderCheckPanel(
    background: Color,
    onCancel: () -> Unit,
    onWebViewClick: () -> Unit,
    checkbox: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .widthIn(max = 332.dp)
                .background(background, MaterialTheme.shapes.extraLarge)
                // A tap beside the box would turn the page
                .pointerInput(Unit) {}
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(MR.strings.cloudflare_challenge_title),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            checkbox()
            FlowRow(horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = onCancel) { Text(stringResource(MR.strings.action_cancel)) }
                TextButton(
                    onClick = {
                        onCancel()
                        onWebViewClick()
                    },
                ) {
                    Text(stringResource(MR.strings.action_open_in_web_view))
                }
            }
        }
    }
}
