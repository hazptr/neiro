package neiro.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.PluralsResource
import eu.kanade.presentation.browse.components.ExtensionIcon
import eu.kanade.presentation.browse.components.GlobalSearchCardRow
import eu.kanade.presentation.browse.components.GlobalSearchErrorResultItem
import eu.kanade.presentation.browse.components.GlobalSearchResultItem
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.RadioMenuItem
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchItemResult
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.core.navigation.BrowseSourceRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.domain.extension.model.ExtensionStore
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Extension
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.TravelExplore
import mihon.icons.materialsymbols.roundedfilled.Error
import neiro.app.OfflineErrors
import neiro.browse.TitleSearchViewModel.SearchedIn
import neiro.look.SectionHeader
import neiro.network.AskingHere
import neiro.network.searchChecks
import neiro.ui.keepHorizontalSwipes
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Search: the installed sources whose name matches as a row of icons, pinned first; then the stores' extensions; then
 * a row into Mihon's global search over every source and titles from the pinned sources (or the recent ones, or every
 * source when those have none), last so that nothing moves as they arrive. A query starting a source's name ([askTitleSearch]) waits for a tap to search
 * titles. Without any source there are the ways to one in place of titles: the disabled extensions ([onOpenDisabled]), then
 * the stores ([onGetSources]).
 */
@Composable
internal fun BrowseSearchContent(
    query: String,
    state: BrowseHomeState,
    titleSearch: TitleSearchViewModel,
    askTitleSearch: Boolean,
    onSearchTitles: () -> Unit,
    onOpenDisabled: () -> Unit,
    onGetSources: () -> Unit,
    actions: BrowseActions,
    onToggleStore: (ExtensionStore) -> Unit,
    contentPadding: PaddingValues,
) {
    AskingHere(titleSearch.neiroAsking)
    val navigator = LocalNavigator.current
    var storeLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    var everyLanguage by rememberSaveable { mutableStateOf(false) }
    val allLanguages = everyLanguage || (state.isAllLanguages && storeLanguage == null)
    // A few store matches until asked
    var allOffers by rememberSaveable(query) { mutableStateOf(false) }
    // For this search only
    var otherStores by rememberSaveable(query) { mutableStateOf(false) }
    var otherLanguages by rememberSaveable(query) { mutableStateOf(false) }

    val found = worked(query, state, storeLanguage, allLanguages, otherStores, otherLanguages) {
        val languages = when {
            allLanguages -> null
            storeLanguage != null -> setOf(storeLanguage!!)
            else -> state.enabledLanguages
        }
        BrowseFound.of(query, state) { storeMatches(it, languages, state.hiddenStores, otherStores, otherLanguages) }
    }
    val titles by titleSearch.state.collectAsStateWithLifecycle()
    val searchedIn by titleSearch.searchedIn.collectAsStateWithLifecycle()
    val searchedQuery by titleSearch.searchedQuery.collectAsStateWithLifecycle()

    val hasSources = state.hasSources
    val asksTitles = hasSources && askTitleSearch && searchedQuery != query.trim()
    val searchesAll = !asksTitles && titles.items.isNotEmpty() && searchedIn == SearchedIn.ALL

    // Of the text before for the moment it takes
    val (yours, disabled, stores, offerLanguages, searchable) = found ?: return
    val offers = stores.shown
    // Of all sources only those with something have a row
    val loading = titles.items.filterValues { it == SearchItemResult.Loading && !searchesAll && !asksTitles }.keys
    val checks = searchChecks(loading, searched = titles.items.keys)
    LazyColumn(contentPadding = contentPadding) {
        if (yours.isNotEmpty() || disabled.isNotEmpty()) {
            item(key = "yours") {
                // Local, so it's there at once and stays put while the title rows arrive below
                LazyRow(
                    modifier = Modifier.keepHorizontalSwipes(),
                    contentPadding = PaddingValues(horizontal = MaterialTheme.padding.small),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(yours, key = { it.key }) { entry ->
                        val first = entry.sources.firstOrNull()
                        val extension = entry.pkgName?.let { state.loaded[it] }
                        when {
                            first != null -> SourceTile(
                                source = first,
                                state = state,
                                onClick = { actions.openSource(first) },
                                onLongClick = { actions.openSheet(SheetTarget.Entry(first.id)) },
                                modifier = Modifier.width(SEARCH_TILE_WIDTH),
                                size = 44.dp,
                            )

                            // Without sources: nothing to open but its sheet
                            extension != null -> ExtensionTile(extension, dimmed = false) {
                                actions.openSheet(SheetTarget.Package(extension.pkgName))
                            }
                        }
                    }
                    items(disabled, key = { "disabled-${it.extension.pkgName}" }) { item ->
                        ExtensionTile(item.extension, dimmed = true) {
                            actions.openSheet(SheetTarget.Package(item.extension.pkgName))
                        }
                    }
                }
            }
        }
        if (found.isInStores) {
            item(key = "stores-header") {
                SectionHeader(stringResource(MR.strings.neiro_browse_in_your_stores)) {
                    // Beside each other on a usual phone
                    FlowRow(Modifier.weight(2.3f), horizontalArrangement = Arrangement.End) {
                        if (state.stores.size > 1) {
                            StoreMenu(stores = state.stores, hidden = state.hiddenStores, onToggle = onToggleStore)
                        }
                        StoreLanguageMenu(
                            label = when {
                                allLanguages -> stringResource(MR.strings.neiro_browse_all_languages)

                                storeLanguage != null -> languageName(storeLanguage!!)

                                else -> state.languageOrder.singleOrNull()?.let { languageName(it) }
                                    ?: stringResource(MR.strings.neiro_browse_your_languages)
                            },
                            languages = offerLanguages,
                            allLanguages = allLanguages,
                            storeLanguage = storeLanguage,
                            onDefault = {
                                everyLanguage = false
                                storeLanguage = null
                            }.takeIf { !state.isAllLanguages },
                            onSelect = {
                                everyLanguage = it == null
                                storeLanguage = it
                            },
                        )
                    }
                }
            }
            items(
                if (allOffers) offers else offers.take(SEARCH_PREVIEW),
                key = { "offer-${it.pkgName}-${it.store.signingKey}" },
            ) { offer ->
                OfferRow(offer = offer, state = state, actions = actions, title = highlighted(offer.name, found.query))
            }
            if (!allOffers && offers.size > SEARCH_PREVIEW) {
                item(key = "offers-more") {
                    ShowMoreRow(MR.plurals.neiro_browse_show_more, offers.size - SEARCH_PREVIEW) { allOffers = true }
                }
            }
            if (stores.inOtherStores > 0) {
                item(key = "offers-stores") {
                    ShowMoreRow(MR.plurals.neiro_browse_more_other_stores, stores.inOtherStores) {
                        otherStores = true
                        // They come last
                        allOffers = true
                    }
                }
            }
            if (stores.inOtherLanguages > 0) {
                item(key = "offers-languages") {
                    ShowMoreRow(MR.plurals.neiro_browse_more_other_languages, stores.inOtherLanguages) {
                        otherLanguages = true
                        allOffers = true
                    }
                }
            }
        }
        if (!hasSources) {
            item(key = "none-yet") { SectionHeader(stringResource(MR.strings.neiro_browse_none_yet)) }
            val count = state.disabled.size
            if (count > 0) {
                item(key = "turn-on") {
                    BrowseListRow(
                        title = AnnotatedString(
                            pluralStringResource(MR.plurals.neiro_browse_disabled_count, count, count),
                        ),
                        onClick = onOpenDisabled,
                        icon = {
                            Icon(
                                imageVector = MaterialSymbols.RoundedFilled.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                    )
                }
            }
            if (state.stores.isEmpty()) {
                storeRows()
            } else {
                item(key = "get-sources") {
                    BrowseListRow(
                        title = AnnotatedString(stringResource(MR.strings.neiro_browse_get_sources)),
                        onClick = onGetSources,
                        icon = {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Extension,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                    )
                }
            }
        }
        if (hasSources && !searchesAll) {
            item(key = "search-all") {
                BrowseListRow(
                    title = AnnotatedString(
                        pluralStringResource(MR.plurals.neiro_browse_search_all, searchable, searchable),
                    ),
                    onClick = { navigator.push(SearchAllRoute(query.trim())) },
                    icon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.TravelExplore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
        }
        if (asksTitles) {
            item(key = "search-titles") {
                BrowseListRow(
                    title = AnnotatedString(stringResource(MR.strings.neiro_browse_search_titles_for, query.trim())),
                    onClick = onSearchTitles,
                    icon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
        } else if (if (hasSources) titles.items.isNotEmpty() else titles.items.values.any(::hasSeries)) {
            // No pins and nothing read yet: no sources to search titles in, so no header
            item(key = "titles-header") {
                SectionHeader(stringResource(MR.strings.neiro_browse_titles)) {
                    HeaderNote(stringResource(searchedIn.label))
                }
            }
            // The first sources get a row each at once, filled in place, so nothing jumps as results land; of all of
            // them those that have something
            val shown = if (searchesAll) titles.items.filterValues { it.isVisible(true) } else titles.items
            shown.forEach { (source, result) ->
                item(key = "titles-${source.id}") {
                    GlobalSearchResultItem(
                        title = source.name,
                        subtitle = LocaleHelper.getLocalizedDisplayName(source.lang),
                        filteredBy = (result as? SearchItemResult.Success)?.filteredBy,
                        onClick = { navigator.push(BrowseSourceRoute(source.id, query.trim())) },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(titleRowHeight())
                                .clipToBounds()
                                .keepHorizontalSwipes(),
                        ) {
                            when {
                                result == SearchItemResult.Loading -> checks.Row(source) { SkeletonCovers() }

                                result is SearchItemResult.Error ->
                                    GlobalSearchErrorResultItem(message = OfflineErrors.message(result.throwable))

                                result is SearchItemResult.Success && result.result.isNotEmpty() ->
                                    GlobalSearchCardRow(
                                        titles = result.result,
                                        getManga = { titleSearch.getManga(it) },
                                        onClick = { navigator.push(MangaRoute(it.id, true)) },
                                        onLongClick = { navigator.push(MangaRoute(it.id, true)) },
                                    )

                                else -> NoTitles()
                            }
                        }
                    }
                }
            }
            if (searchesAll) {
                if (titles.progress < titles.total) {
                    item(key = "titles-loading") {
                        Box(Modifier.fillMaxWidth().height(titleRowHeight()).clipToBounds()) { SkeletonCovers() }
                    }
                } else if (shown.isEmpty()) {
                    val error = titles.items.values.firstOrNull()?.takeIf { titles.items.values.all(::isError) }
                    item(key = "titles-none") {
                        if (error is SearchItemResult.Error) {
                            GlobalSearchErrorResultItem(message = OfflineErrors.message(error.throwable))
                        } else {
                            NoTitles()
                        }
                    }
                }
            }
        }
    }
}

private fun hasSeries(result: SearchItemResult) = result is SearchItemResult.Success && result.result.isNotEmpty()

private fun isError(result: SearchItemResult) = result is SearchItemResult.Error

@Composable
private fun NoTitles() = Text(
    text = stringResource(MR.strings.no_results_found),
    modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
)

@Composable
private fun ShowMoreRow(text: PluralsResource, count: Int, onClick: () -> Unit) {
    BrowseListRow(
        title = AnnotatedString(pluralStringResource(text, count, count)),
        onClick = onClick,
        icon = {
            Icon(
                imageVector = MaterialSymbols.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
    )
}

private const val SEARCH_PREVIEW = 5

/** The height of Mihon's row of title cards with three-line titles, which every state of a title row keeps. */
@Composable
private fun titleRowHeight(): Dp = with(LocalDensity.current) { CARD_ROW_FIXED + (CARD_LINE * 3).toDp() }

// The row's padding, the card's padding, a 96 dp wide card's cover and its title's padding
private val CARD_ROW_FIXED = 16.dp + 8.dp + 132.dp + 8.dp

private val CARD_LINE = 18.sp

/** Cover-shaped placeholders while a source's titles load, laid out like Mihon's card row. */
@Composable
private fun SkeletonCovers() {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        modifier = Modifier
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .padding(MaterialTheme.padding.small),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        repeat(SKELETON_COVERS) {
            Column(modifier = Modifier.width(96.dp).padding(4.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .clip(MaterialTheme.shapes.small)
                        .background(color),
                )
                Box(
                    modifier = Modifier
                        .padding(4.dp)
                        .fillMaxWidth(0.8f)
                        .height(12.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(color),
                )
            }
        }
    }
}

private const val SKELETON_COVERS = 5

private val SEARCH_TILE_WIDTH = 72.dp

/** An extension among the matches, opening its sheet: one without sources, or a disabled one, [dimmed]. */
@Composable
private fun ExtensionTile(extension: Extension.Installed, dimmed: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(SEARCH_TILE_WIDTH)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .alpha(if (dimmed) 0.5f else 1f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        InstalledIcon(extension, size = 44.dp)
        Text(
            text = extension.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StoreLanguageMenu(
    label: String,
    languages: List<String>,
    allLanguages: Boolean,
    storeLanguage: String?,
    onDefault: (() -> Unit)?,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(label, Modifier.weight(1f, fill = false), overflow = TextOverflow.Ellipsis, maxLines = 1)
            Icon(imageVector = MaterialSymbols.Rounded.KeyboardArrowDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (onDefault != null) {
                RadioMenuItem(
                    text = { Text(text = stringResource(MR.strings.neiro_browse_your_languages)) },
                    isChecked = !allLanguages && storeLanguage == null,
                ) {
                    onDefault()
                    expanded = false
                }
            }
            RadioMenuItem(
                text = { Text(text = stringResource(MR.strings.neiro_browse_all_languages)) },
                isChecked = allLanguages,
            ) {
                onSelect(null)
                expanded = false
            }
            languages.forEach { language ->
                RadioMenuItem(
                    text = { Text(text = LocaleHelper.getSourceDisplayName(language, context)) },
                    isChecked = storeLanguage == language,
                ) {
                    onSelect(language)
                    expanded = false
                }
            }
        }
    }
}

/** A store extension with its store line and Install. */
@Composable
internal fun OfferRow(
    offer: Extension.Available,
    state: BrowseHomeState,
    actions: BrowseActions,
    title: AnnotatedString = AnnotatedString(offer.name),
) {
    val step = state.step(offer.pkgName)
    BrowseListRow(
        title = title,
        onClick = { if (step.isCompleted()) actions.install(offer) },
        icon = {
            ProgressRing(step) { modifier ->
                ExtensionIcon(extension = offer, modifier = modifier)
            }
        },
        subtitle = {
            if (offer.pkgName in state.refused) {
                SubtitleText(stringResource(MR.strings.neiro_sources_not_allowed), MaterialTheme.colorScheme.error)
                return@BrowseListRow
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    StoreLine(offer, listOf(languageName(offer.offerLanguage())))
                }
                ContentWarningPill(offer.contentWarning, Modifier.padding(start = 6.dp))
            }
        },
        trailing = {
            if (step.isCompleted()) {
                RowButton(
                    text = stringResource(
                        if (step == InstallStep.Error) {
                            MR.strings.action_retry
                        } else {
                            MR.strings.ext_install
                        },
                    ),
                    onClick = { actions.install(offer) },
                )
            } else {
                IconButton(onClick = { actions.cancel(offer) }) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Close,
                        contentDescription = stringResource(MR.strings.action_cancel),
                    )
                }
            }
        },
    )
}
