package neiro.browse

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.paging.compose.LazyPagingItems
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarTitle
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.roundedfilled.Favorite
import neiro.live.LivePages
import neiro.live.LiveSeries
import neiro.look.LocalLook
import neiro.look.Look
import neiro.look.LookIcon
import neiro.look.LookLiveBar
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookIcon
import neiro.look.lookMargin
import neiro.preview.contentRatingLabel
import neiro.preview.firstOf
import neiro.preview.scoreText
import neiro.preview.statusText
import neiro.preview.translatedFrom
import neiro.related.RelatedTitlesSheetHost
import neiro.related.RelatedTitlesSupport
import neiro.related.rememberRelatedTitlesSheet
import neiro.story.Quiet
import neiro.story.Word
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.source.model.legacyLang
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun rememberBrowsePreview(): BrowsePreviewViewModel = metroViewModel<BrowsePreviewViewModel>()

/** The preview of the series tapped in a source's list, over the whole screen; sideways is the next series in it. */
@Composable
fun BrowsePreviewHost(preview: BrowsePreviewViewModel, browse: BrowseSourceViewModel, source: Source) {
    preview.source = source
    AnimatedVisibility(
        visible = preview.isOpen,
        enter = fadeIn() + slideInVertically { it / 6 },
        exit = fadeOut() + slideOutVertically { it / 6 },
    ) {
        Surface(Modifier.fillMaxSize()) {
            BackHandler(enabled = preview.isOpen, onBack = preview::close)
            val list = preview.list
            // Back from another screen the list needs a moment before it has its series again
            if (list != null && list.itemCount > 0) key(preview.opened) { SeriesPager(preview, browse, list) }
        }
    }
}

@Composable
private fun SeriesPager(
    preview: BrowsePreviewViewModel,
    browse: BrowseSourceViewModel,
    list: LazyPagingItems<StateFlow<Manga>>,
) {
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(
        initialPage = remember { preview.shownId?.let(preview::indexOf) ?: 0 },
    ) { list.itemCount }
    // Back from the reader, the web view or the series page: what didn't load is tried again
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumed++
        onPauseOrDispose {}
    }
    val settled = pager.settledPage.takeIf { it < list.itemCount }?.let { list.peek(it)?.value }
    LaunchedEffect(settled?.id, resumed) {
        if (settled == null || resumed == 0) return@LaunchedEffect
        val next = (pager.settledPage + 1).takeIf { it < list.itemCount }?.let { list.peek(it)?.value }
        preview.show(settled, next)
    }

    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { index ->
        // Reading it through the list makes it load its next page near the end
        val manga = (if (index < list.itemCount) list[index] else null)
            ?.collectAsState()?.value
            ?: return@HorizontalPager
        SeriesPreview(
            series = preview.series(manga),
            manga = manga,
            active = settled?.id == manga.id,
            onNext = if (index + 1 < list.itemCount) {
                { scope.launch { pager.animateScrollToPage(index + 1) } }
            } else {
                null
            },
            onLibrary = {
                scope.launch(Dispatchers.IO) {
                    val duplicates = browse.getDuplicateLibraryManga(manga)
                    when {
                        manga.favorite -> browse.setDialog(BrowseSourceViewModel.Dialog.RemoveManga(manga))
                        duplicates.isNotEmpty() ->
                            browse.setDialog(BrowseSourceViewModel.Dialog.AddDuplicateManga(manga, duplicates))
                        else -> browse.addFavorite(manga)
                    }
                }
            },
            onReading = preview::onReading,
            onClose = preview::close,
        )
    }
}

@Composable
private fun SeriesPreview(
    series: LiveSeries,
    manga: Manga,
    active: Boolean,
    onNext: (() -> Unit)?,
    onLibrary: () -> Unit,
    onReading: (LiveSeries) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val state by series.state.collectAsState()
    val ready = state as? LiveSeries.State.Ready
    val openSeries: () -> Unit = { navigator.push(MangaRoute(manga.id, true)) }
    var related by remember(series) { mutableStateOf(false) }
    val hasRelated = remember(series, ready != null) { RelatedTitlesSupport.capabilities(series.source).any }

    Column(Modifier.fillMaxSize()) {
        TopRow(manga.title, series.source.name, openSeries, onClose)
        Box(Modifier.weight(1f)) {
            LivePages(
                series = series,
                manga = manga,
                active = active,
                openWebView = navigator::push,
                modifier = Modifier.fillMaxSize(),
                header = {
                    About(
                        manga,
                        series.source.legacyLang,
                        openSeries,
                        onRelated = {
                            related = true
                        }.takeIf { hasRelated },
                    )
                },
                footer = if (hasRelated) {
                    {
                        val label = stringResource(MR.strings.related_titles_more_like_this)
                        val look = appLook.seriesLink(label, { related = true }, Modifier.padding(vertical = 16.dp))
                        if (!look) {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                TextButton(onClick = { related = true }) {
                                    Text(label)
                                }
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }
        val onRead: (() -> Unit)? = ready?.let {
            {
                // Before the reader opens, so the two don't load the same pages
                onReading(series)
                series.read(context)
            }
        }
        val look = appLook.liveBar(
            LookLiveBar(
                cover = manga.asMangaCover(),
                continuing = ready?.continuing == true,
                chapterNumber = ready?.chapter?.chapterNumber ?: -1.0,
                favorite = manga.favorite,
                onRead = onRead,
                onLibrary = onLibrary,
                onNext = onNext,
            ),
        )
        if (!look) {
            BottomRow(
                continuing = ready?.continuing == true,
                favorite = manga.favorite,
                onRead = onRead,
                onLibrary = onLibrary,
                onNext = onNext,
            )
        }
    }

    if (related) RelatedSheet(manga, series) { related = false }
}

@Composable
private fun TopRow(title: String, source: String, onSeries: () -> Unit, onClose: () -> Unit) {
    AppBar(
        titleContent = {
            AppBarTitle(title, Modifier.fillMaxWidth().clickable(onClick = onSeries), subtitle = source)
        },
        navigateUp = onClose,
        navigationIcon = MaterialSymbols.Rounded.Close,
        actions = {
            Word(stringResource(MR.strings.chapters) + " ›", onSeries, color = lookColors.accent)
        },
    )
}

@Composable
private fun About(manga: Manga, sourceLanguage: String, onSeries: () -> Unit, onRelated: (() -> Unit)?) {
    // A look's link is a row of its own, under the cover
    val linked = LocalLook.current != Look.MATERIAL
    Row(Modifier.fillMaxWidth().padding(horizontal = lookMargin(16.dp), vertical = 8.dp)) {
        MangaCover.Book(data = manga, modifier = Modifier.width(120.dp), onClick = onSeries)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            val facts = listOfNotNull(
                scoreText(manga),
                manga.author?.let(::firstOf),
                statusText(manga.status),
                translatedFrom(manga, sourceLanguage),
                manga.contentRating?.let { stringResource(contentRatingLabel(it)) },
            )
            if (facts.isNotEmpty()) {
                Quiet(facts.joinToString(" · "), Modifier.padding(bottom = 6.dp), maxLines = 2)
            }
            Text(
                text = remember(manga.description) { plainDescription(manga.description) },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
            if (onRelated != null && !linked) {
                TextButton(onClick = onRelated, contentPadding = PaddingValues(0.dp)) {
                    Text(stringResource(MR.strings.related_titles_more_like_this))
                }
            }
        }
    }
    if (onRelated != null && linked) {
        val _ = appLook.seriesLink(stringResource(MR.strings.related_titles_more_like_this), onRelated, Modifier)
    }
}

@Composable
private fun BottomRow(
    continuing: Boolean,
    favorite: Boolean,
    onRead: (() -> Unit)?,
    onLibrary: () -> Unit,
    onNext: (() -> Unit)?,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(
                onClick = { onRead?.invoke() },
                enabled = onRead != null,
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Text(
                    text = stringResource(
                        if (continuing) MR.strings.neiro_updates_continue else MR.strings.neiro_live_start,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            IconButton(onClick = onLibrary) {
                Icon(
                    imageVector = lookIcon(
                        LookIcon.FAVOURITE,
                        or = if (favorite) {
                            MaterialSymbols.RoundedFilled.Favorite
                        } else {
                            MaterialSymbols.Rounded.Favorite
                        },
                        selected = favorite,
                    ),
                    contentDescription = stringResource(
                        if (favorite) MR.strings.in_library else MR.strings.add_to_library,
                    ),
                    tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = { onNext?.invoke() }, enabled = onNext != null) {
                Icon(
                    MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                    stringResource(MR.strings.neiro_live_next),
                )
            }
        }
    }
}

@Composable
private fun RelatedSheet(manga: Manga, series: LiveSeries, onClosed: () -> Unit) {
    val sheet = rememberRelatedTitlesSheet(manga.id)
    RelatedTitlesSheetHost(manga, series.source)
    LaunchedEffect(sheet) {
        // Bound by the host first
        sheet.bind(manga, series.source, null)
        sheet.open()
        var opened = false
        combine(sheet.state, sheet.add.dialog) { state, adding ->
            state.open to (state.removing != null || adding != null)
        }.collect { (open, asking) ->
            if (open) opened = true
            if (opened && !open && !asking) onClosed()
        }
    }
}

/** A source's description without links, Markdown marks and blank lines. */
internal fun plainDescription(text: String?): String = text.orEmpty()
    .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
    .replace(Regex("https?://\\S+"), "")
    .replace(Regex("<[^>]+>"), "")
    .replace(Regex("[*_#`>\\\\]{1,3}"), "")
    .lines().map { it.trim() }.filter { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }
    .joinToString("\n")
