package neiro.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.presentation.util.formattedMessage
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.flow.distinctUntilChanged
import mihon.core.navigation.WebViewRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Refresh
import neiro.look.lookEmpty
import neiro.look.lookListHeading
import neiro.look.lookMargin
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.screens.LoadingScreen
import kotlin.time.Clock

/**
 * A series' live pages, scrolling, from where [series] starts; nothing here knows what is around it. Off screen
 * ([active] false, as the neighbours in a sideways pager) it only draws what it has. [LiveSeriesDeck] says which series
 * load. [header] and [footer] scroll with the pages; a series he has read starts past the header.
 */
@Composable
internal fun LivePages(
    series: LiveSeries,
    manga: Manga,
    active: Boolean,
    openWebView: (WebViewRoute) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val state by series.state.collectAsState()
    val ready = state as? LiveSeries.State.Ready
    LazyColumn(
        state = series.listState,
        modifier = modifier.onGloballyPositioned { series.listTop = it.positionInWindow().y },
        contentPadding = contentPadding,
    ) {
        if (header != null) item(key = "header") { header() }
        chapterItems(series, state, manga, openWebView)
        if (ready != null && footer != null) item(key = "footer") { footer() }
    }
    if (ready != null && active) FollowPages(series, ready, headings = if (header != null) 1 else 0)
}

/** Tells the loader which page is on screen, and starts a series he has read at its chapter. */
@Composable
internal fun FollowPages(series: LiveSeries, ready: LiveSeries.State.Ready, headings: Int) {
    LaunchedEffect(ready) {
        if (!series.placed) {
            series.placed = true
            if (ready.continuing && series.listState.firstVisibleItemIndex == 0) series.listState.scrollToItem(headings)
        }
        snapshotFlow {
            val layout = series.listState.layoutInfo
            val line = layout.viewportStartOffset + layout.viewportSize.height / 4
            val visible = layout.visibleItemsInfo.filter { it.key is Int }
            (visible.firstOrNull { it.offset + it.size > line } ?: visible.lastOrNull())?.key as Int?
        }
            .distinctUntilChanged()
            .collect { index ->
                if (index == null && series.reached != null) return@collect
                val page = ready.pages.firstOrNull { it.index == index } ?: ready.pages.first()
                series.reached = page.index
                ready.loader.onPageSelected(page)
            }
    }
}

/** What [series] shows in a list: its pages, or what stands in for them. */
internal fun LazyListScope.chapterItems(
    series: LiveSeries,
    state: LiveSeries.State,
    manga: Manga,
    openWebView: (WebViewRoute) -> Unit,
) {
    when (state) {
        LiveSeries.State.Loading -> item(key = "loading") {
            LoadingScreen(Modifier.height(240.dp))
        }
        LiveSeries.State.NoChapters -> item(key = "none") {
            Problem(
                modifier = Modifier.fillParentMaxHeight(PROBLEM_HEIGHT),
                label = stringResource(MR.strings.neiro_live_no_chapters),
                message = null,
                onWebView = webView(series, manga, null, openWebView),
                webViewFirst = false,
                onRetry = series::retry,
            )
        }
        is LiveSeries.State.Failed -> item(key = "failed") {
            val message = with(LocalContext.current) { state.error.formattedMessage }
            val locked = state.chapter?.isSold(Clock.System.now()) == true || LOCKED.containsMatchIn(message)
            Problem(
                modifier = Modifier.fillParentMaxHeight(PROBLEM_HEIGHT),
                label = stringResource(if (locked) MR.strings.neiro_view_locked else MR.strings.neiro_live_failed),
                message = message,
                onWebView = webView(series, manga, state.chapter, openWebView),
                webViewFirst = locked || WEB_VIEW.containsMatchIn(message),
                onRetry = series::retry,
            )
        }
        is LiveSeries.State.Ready -> {
            item(key = "chapter") {
                Text(
                    text = state.chapter.name,
                    style = lookListHeading()
                        ?: MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = lookMargin(16.dp), vertical = 12.dp),
                )
            }
            val gap = series.isPaged(manga)
            items(items = state.pages, key = { it.index }, contentType = { "page" }) { page ->
                LivePage(series, page, state.loader)
                if (gap) Spacer(Modifier.height(8.dp))
            }
        }
    }
}

private fun webView(
    series: LiveSeries,
    manga: Manga,
    chapter: Chapter?,
    open: (WebViewRoute) -> Unit,
): (() -> Unit)? {
    val source = series.source as? HttpSource ?: return null
    return {
        val url = runCatching {
            if (chapter != null) source.getChapterUrl(chapter.toSChapter()) else source.getMangaUrl(manga.toSManga())
        }.getOrDefault(source.getHomeUrl())
        open(WebViewRoute(url = url, initialTitle = manga.title, sourceId = source.id))
    }
}

@Composable
private fun Problem(
    label: String,
    message: String?,
    onWebView: (() -> Unit)?,
    webViewFirst: Boolean,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val actions = listOfNotNull(
        onRetry?.let { EmptyScreenAction(MR.strings.action_retry, MaterialSymbols.Rounded.Refresh, it) },
        onWebView?.let {
            EmptyScreenAction(MR.strings.action_open_in_web_view, MaterialSymbols.Rounded.Public, it)
        },
    )
    val look = lookEmpty(
        message = listOfNotNull(label, message).joinToString("\n"),
        actions = if (webViewFirst) actions.reversed() else actions,
        modifier = modifier,
    )
    if (look) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val webViewLabel = stringResource(MR.strings.action_open_in_web_view)
            if (onRetry != null) {
                val retry = stringResource(MR.strings.action_retry)
                if (webViewFirst) OutlinedButton(onRetry) { Text(retry) } else Button(onRetry) { Text(retry) }
            }
            if (onWebView != null) {
                if (webViewFirst) {
                    Button(onWebView) { Text(webViewLabel) }
                } else {
                    OutlinedButton(onWebView) { Text(webViewLabel) }
                }
            }
        }
    }
}

/** How much of the list a look's own page for what went wrong takes; it scrolls inside, so it needs a height. */
private const val PROBLEM_HEIGHT = 0.7f

private val LOCKED = Regex(
    "log ?in|logged|sign ?in|account|locked|purchas|premium|paid|\\bcoins?\\b|\\bpoints?\\b|subscri|unlock",
    RegexOption.IGNORE_CASE,
)
private val WEB_VIEW = Regex("web ?view|cloudflare|captcha|challenge|HTTP error 403", RegexOption.IGNORE_CASE)
