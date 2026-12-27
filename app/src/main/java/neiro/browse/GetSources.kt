package neiro.browse

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.style.TextOverflow
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.CheckMenuItem
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.domain.extension.model.ExtensionStore
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Extension
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import neiro.extension.StoreIcon
import neiro.look.SectionHeader
import neiro.look.lookMargin
import neiro.scroll.ListSection
import neiro.scroll.rememberSectionLabels
import neiro.setup.needLines
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.source.local.isLocal

/** Browse's Get sources row: the same list as on first run, as a page of Browse, so its installs carry on there. */
@Composable
internal fun GetSourcesPage(
    state: BrowseHomeState,
    viewModel: BrowseHomeViewModel,
    actions: BrowseActions,
    onAddLanguage: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(MR.strings.neiro_browse_get_sources),
                navigateUp = onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { contentPadding ->
        if (state.isLoading) {
            LoadingScreen(Modifier.padding(contentPadding))
            return@Scaffold
        }
        GetSourcesContent(
            state = state,
            firstRun = false,
            actions = actions,
            onToggleLanguage = viewModel::toggleLanguage,
            onAllLanguagesOff = { viewModel.setAllLanguages(false) },
            onAddLanguage = onAddLanguage,
            onToggleStore = viewModel::toggleStore,
            onToggleAdult = viewModel::toggleAdultOffers,
            contentPadding = contentPadding,
        )
    }
}

/**
 * Getting sources: the languages read (Mihon's enabled languages, the device's preselected by Mihon), then the stores'
 * extensions in them with Install. On first run the Local source sits on top; without stores, the ways to one
 * ([storeRows]).
 */
@Composable
internal fun GetSourcesContent(
    state: BrowseHomeState,
    firstRun: Boolean,
    actions: BrowseActions,
    onToggleLanguage: (String) -> Unit,
    onAllLanguagesOff: () -> Unit,
    onAddLanguage: () -> Unit,
    onToggleStore: (ExtensionStore) -> Unit,
    onToggleAdult: () -> Unit,
    contentPadding: PaddingValues,
) {
    val chosen = state.languageOrder
    val sections = remember(state.browsableOffers, chosen) {
        offerSections(offersIn(state.browsableOffers, state.enabledLanguages), chosen)
    }
    val suggestions = remember(state.available, state.enabledLanguages) { getSourcesSuggestions(state) }
    val local = state.sources.find { it.isLocal() }

    val context = LocalContext.current
    val labels = rememberSectionLabels(sections) {
        sections.map { (language, list) ->
            ListSection(
                key = "section-$language",
                title = LocaleHelper.getSourceDisplayName(language, context),
                rows = list.map { offerKey(language, it) to it.name },
            )
        }
    }

    FastScrollLazyColumn(contentPadding = contentPadding, labels = labels) {
        if (firstRun) needLines { it.isAboutSources }
        if (state.stores.isEmpty()) {
            item(key = "no-sources") { SectionHeader(stringResource(MR.strings.neiro_browse_none_yet)) }
            storeRows()
        }
        if (firstRun && local != null) {
            if (state.stores.isNotEmpty()) {
                item(key = "yours-header") { SectionHeader(stringResource(MR.strings.neiro_browse_your_sources)) }
            }
            item(key = "local") {
                EntryRow(entry = SourceEntry.Single(local, null), state = state, actions = actions)
            }
        }
        if (state.stores.isEmpty()) return@FastScrollLazyColumn
        if (firstRun) {
            item(key = "title") {
                Text(
                    text = stringResource(MR.strings.neiro_browse_get_sources),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(
                        start = lookMargin(MaterialTheme.padding.medium),
                        top = MaterialTheme.padding.large,
                    ),
                )
            }
        }
        item(key = "languages-header") { SectionHeader(stringResource(MR.strings.neiro_browse_languages_you_read)) }
        item(key = "languages") {
            // One to accessibility services, so their focus goes from the + to the chip that comes with the pick
            val addOrAll = remember {
                movableContentOf { isAll: Boolean, onClick: () -> Unit ->
                    BrowseChip(
                        text = if (isAll) stringResource(MR.strings.neiro_browse_all_languages) else "",
                        onClick = onClick,
                        selected = isAll,
                        leadingIcon = if (isAll) MaterialSymbols.Rounded.Check else MaterialSymbols.Rounded.Add,
                        contentDescription = stringResource(MR.strings.neiro_browse_add_language).takeIf { !isAll },
                    )
                }
            }
            // A second quick tap on All languages isn't for the language that comes in its place
            var offAt by remember { mutableLongStateOf(0) }
            val doubleTap = LocalViewConfiguration.current.doubleTapTimeoutMillis
            FlowRow(
                modifier = Modifier.padding(horizontal = lookMargin(MaterialTheme.padding.medium)),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                if (state.isAllLanguages) {
                    addOrAll(true) {
                        offAt = SystemClock.uptimeMillis()
                        onAllLanguagesOff()
                    }
                }
                val languages = if (state.isAllLanguages) emptyList() else chosen.filter { it != MULTI } + suggestions
                languages.forEach { language ->
                    val on = language in state.enabledLanguages
                    BrowseChip(
                        text = languageName(language),
                        onClick = { if (SystemClock.uptimeMillis() - offAt > doubleTap) onToggleLanguage(language) },
                        selected = on,
                        leadingIcon = if (on) MaterialSymbols.Rounded.Check else null,
                    )
                }
                if (state.hasAdultOffers) {
                    BrowseChip(
                        text = stringResource(MR.strings.ext_content_warning_nsfw),
                        onClick = onToggleAdult,
                        selected = state.showAdultOffers,
                        leadingIcon = if (state.showAdultOffers) MaterialSymbols.Rounded.Check else null,
                    )
                }
                if (!state.isAllLanguages) addOrAll(false, onAddLanguage)
            }
        }
        sections.forEachIndexed { index, (language, list) ->
            item(key = "section-$language") {
                SectionHeader(
                    stringResource(MR.strings.neiro_browse_language_count, languageName(language), list.size),
                ) {
                    if (index == 0 && state.stores.size > 1) {
                        // Many names leave the heading its half
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            StoreMenu(stores = state.stores, hidden = state.hiddenStores, onToggle = onToggleStore)
                        }
                    }
                }
            }
            items(list, key = { offerKey(language, it) }) { offer ->
                OfferRow(offer = offer, state = state, actions = actions)
            }
        }
        val nothing = if (sections.isEmpty()) nothingToGet(state) else null
        if (nothing != null) {
            item(key = "nothing") {
                Text(
                    text = stringResource(nothing),
                    modifier = Modifier.padding(
                        horizontal = lookMargin(MaterialTheme.padding.medium),
                        vertical = MaterialTheme.padding.medium,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (sections.isEmpty() && state.stores.size > 1 && state.hiddenStores.isNotEmpty()) {
            item(key = "stores-only") {
                SectionHeader(stringResource(MR.strings.neiro_browse_in_your_stores)) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        StoreMenu(stores = state.stores, hidden = state.hiddenStores, onToggle = onToggleStore)
                    }
                }
            }
        }
    }
}

private fun offerKey(language: String, offer: Extension.Available) =
    "offer-$language-${offer.pkgName}-${offer.store.signingKey}"

/** What Get sources says when it lists nothing; null while the stores haven't answered. */
internal fun nothingToGet(state: BrowseHomeState): StringResource? {
    if (state.isRefreshing || state.available.isEmpty()) return null
    val inStores = state.available.filter { it.store.indexUrl !in state.hiddenStores }
    return if (!state.isAllLanguages && offersIn(inStores, state.enabledLanguages).isEmpty()) {
        MR.strings.neiro_browse_none_in_languages
    } else {
        MR.strings.neiro_browse_none_left
    }
}

/** A few more languages the stores offer most, to pick with one tap. */
internal fun getSourcesSuggestions(state: BrowseHomeState): List<String> =
    state.available.flatMap { ext -> ext.sources.map { it.lang }.distinct() }
        .filter { it != MULTI && it.isNotEmpty() && it !in state.enabledLanguages }
        .groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }
        .take(SUGGESTED_LANGUAGES)
        .map { it.key }

private const val SUGGESTED_LANGUAGES = 4

/** "All stores" or the stores shown, opening a menu that turns each store's extensions on and off. */
@Composable
internal fun StoreMenu(stores: List<ExtensionStore>, hidden: Set<String>, onToggle: (ExtensionStore) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val shown = stores.filter { it.indexUrl !in hidden }
    Box {
        TextButton(onClick = { expanded = true }) {
            Text(
                text = if (shown.size == stores.size) {
                    stringResource(MR.strings.neiro_browse_all_stores)
                } else {
                    shown.joinToString(", ") { it.name }
                },
                modifier = Modifier.weight(1f, fill = false),
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
            )
            Icon(imageVector = MaterialSymbols.Rounded.KeyboardArrowDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            stores.sortedBy { it.name.lowercase() }.forEach { store ->
                CheckMenuItem(
                    text = { Text(text = store.name) },
                    checked = store.indexUrl !in hidden,
                    onCheckedChange = { onToggle(store) },
                    leadingIcon = {
                        StoreIcon(store, size = MenuDefaults.LeadingIconSize) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Extension,
                                contentDescription = null,
                                modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                            )
                        }
                    },
                )
            }
        }
    }
}
