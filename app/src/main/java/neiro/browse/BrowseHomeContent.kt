package neiro.browse

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.roundedfilled.Error
import neiro.extension.StoreLabel
import neiro.look.ChoiceWords
import neiro.look.LookChip
import neiro.look.PlaceWord
import neiro.look.SectionHeader
import neiro.look.WordKind
import neiro.look.lookMargin
import neiro.scroll.ListSection
import neiro.scroll.rememberSectionLabels
import neiro.setup.needLines
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.source.local.isLocal

/** The main list: language chips, the pinned dock, the sources by language, then Get sources. */
@Composable
internal fun BrowseHomeContent(
    state: BrowseHomeState,
    selected: String?,
    actions: BrowseActions,
    onSelect: (String?) -> Unit,
    onHideLanguage: (String) -> Unit,
    onAddLanguage: () -> Unit,
    onOpenDisabled: () -> Unit,
    onGetSources: () -> Unit,
    contentPadding: PaddingValues,
) {
    val languageOrder = state.languageOrder
    // Null while the list shows sources
    val updates = remember(state.updates, state.entryOf, state.sourceless, selected) {
        if (selected == UPDATES) state.updates.map { it to state.updateEntry(it) } else null
    }
    val groups = remember(
        state.sources,
        state.extensionOf,
        state.sourceless,
        state.enabledLanguages,
        state.hiddenSources,
        selected,
    ) {
        groupSources(
            sources = state.sources,
            extensionOf = state.extensionOf,
            enabledLanguages = state.enabledLanguages,
            hiddenSources = state.hiddenSources,
            selected = selected,
            languageOrder = languageOrder,
            sourceless = state.sourceless,
        )
    }
    val offerCount = remember(state.browsableOffers, state.enabledLanguages) {
        offersIn(state.browsableOffers, state.enabledLanguages).size
    }
    val hidden = remember(state.entryOf, state.hiddenSources) {
        state.hiddenSources.mapNotNull { state.entryOf[it] }
            .distinctBy { it.key }
            .sortedBy { it.name.lowercase() }
    }
    var pinnedOpen by rememberSaveable { mutableStateOf(true) }
    var hiddenOpen by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints {
        val columns = dockColumns(maxWidth.value.toInt())
        val (dock, overflow) = remember(state.pinned, columns) { splitDock(state.pinned, columns) }
        val context = LocalContext.current
        val labels = rememberSectionLabels(groups, overflow, pinnedOpen, hidden, hiddenOpen, updates) {
            fun rows(prefix: String, entries: List<SourceEntry>) = entries.map { "$prefix-${it.key}" to it.name }
            if (updates != null) {
                val title = context.stringResource(MR.strings.ext_updates_pending)
                return@rememberSectionLabels listOf(
                    ListSection(
                        UPDATES,
                        title,
                        rows(
                            UPDATES,
                            updates.map {
                                it.second
                            },
                        ),
                    ),
                )
            }
            buildList {
                if (overflow.isNotEmpty()) {
                    val title = context.stringResource(MR.strings.neiro_browse_more_pinned, overflow.size)
                    // In the user's own order: no letters
                    add(ListSection("more-pinned", title, overflow.map { "pinned-${it.id}" to "" }))
                }
                groups.forEach {
                    val title = LocaleHelper.getSourceDisplayName(it.language, context)
                    add(ListSection("header-${it.language}", title, rows(it.language, it.entries)))
                }
                if (hidden.isNotEmpty()) {
                    val title = context.stringResource(MR.strings.neiro_browse_hidden_count, hidden.size)
                    add(ListSection("hidden", title, rows("hidden", hidden)))
                }
            }
        }
        FastScrollLazyColumn(contentPadding = contentPadding, labels = labels) {
            needLines { it.isAboutSources }
            item(key = "chips", contentType = "chips") {
                LanguageChips(
                    disabledCount = state.disabled.size,
                    updateCount = state.updates.size,
                    languages = state.languageWords,
                    isAllLanguages = state.isAllLanguages,
                    selected = selected,
                    onSelect = onSelect,
                    onHide = onHideLanguage,
                    onAdd = onAddLanguage,
                    onOpenDisabled = onOpenDisabled,
                )
            }
            if (updates != null) {
                updateRows(updates, state, actions)
                return@FastScrollLazyColumn
            }
            if (dock.isNotEmpty()) {
                item(key = "dock", contentType = "dock") {
                    Dock(sources = dock, columns = columns, state = state, actions = actions)
                }
            }
            if (overflow.isNotEmpty()) {
                collapsible(
                    key = "more-pinned",
                    title = { stringResource(MR.strings.neiro_browse_more_pinned, overflow.size) },
                    open = pinnedOpen,
                    onToggle = { pinnedOpen = !pinnedOpen },
                )
                if (pinnedOpen) {
                    items(overflow, key = { "pinned-${it.id}" }, contentType = { "entry" }) { source ->
                        EntryRow(
                            entry = SourceEntry.Single(source, state.extensionOf[source.id]?.first),
                            state = state,
                            actions = actions,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
            groups.forEach { group ->
                item(key = "header-${group.language}", contentType = "header") {
                    SectionHeader(text = languageName(group.language), modifier = Modifier.animateItem())
                }
                items(group.entries, key = { "${group.language}-${it.key}" }, contentType = { "entry" }) { entry ->
                    EntryRow(
                        entry = entry,
                        state = state,
                        actions = actions,
                        highlight = selected,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            if (hidden.isNotEmpty()) {
                collapsible(
                    key = "hidden",
                    title = { stringResource(MR.strings.neiro_browse_hidden_count, hidden.size) },
                    open = hiddenOpen,
                    onToggle = { hiddenOpen = !hiddenOpen },
                )
                if (hiddenOpen) {
                    items(hidden, key = { "hidden-${it.key}" }, contentType = { "entry" }) { entry ->
                        EntryRow(
                            entry = entry,
                            state = state,
                            actions = actions,
                            enabled = false,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
            if (state.stores.isEmpty()) {
                storeRows()
            } else {
                item(key = "get-sources", contentType = "get-sources") {
                    GetSourcesRow(count = offerCount, onClick = onGetSources)
                }
            }
        }
    }
}

/** The extensions whose update is up to the user, under a button for all of them. */
private fun LazyListScope.updateRows(
    updates: List<Pair<Extension.Installed, SourceEntry>>,
    state: BrowseHomeState,
    actions: BrowseActions,
) {
    item(key = UPDATES, contentType = "header") {
        SectionHeader(text = stringResource(MR.strings.ext_updates_pending), modifier = Modifier.animateItem()) {
            // Over the rows' own
            Box(Modifier.padding(end = lookMargin(MaterialTheme.padding.medium) - MaterialTheme.padding.small)) {
                RowButton(
                    text = stringResource(MR.strings.ext_update_all),
                    onClick = actions.updateAll,
                    enabled = updates.all { (extension) -> state.needsUpdate(extension) },
                )
            }
        }
    }
    items(updates, key = { (_, entry) -> "$UPDATES-${entry.key}" }, contentType = { "entry" }) { (extension, entry) ->
        EntryRow(
            entry = entry,
            state = state,
            actions = actions,
            extension = extension,
            modifier = Modifier.animateItem(),
        )
    }
}

private fun LazyListScope.collapsible(
    key: String,
    title: @Composable () -> String,
    open: Boolean,
    onToggle: () -> Unit,
) {
    item(key = key, contentType = "header") {
        SectionHeader(
            text = title(),
            modifier = Modifier
                .animateItem()
                .clickable(onClick = onToggle),
        ) {
            Icon(
                imageVector = if (open) {
                    MaterialSymbols.Rounded.KeyboardArrowUp
                } else {
                    MaterialSymbols.Rounded.KeyboardArrowDown
                },
                contentDescription = null,
                modifier = Modifier.padding(end = MaterialTheme.padding.small),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LanguageChips(
    disabledCount: Int,
    updateCount: Int,
    languages: List<String>,
    isAllLanguages: Boolean,
    selected: String?,
    onSelect: (String?) -> Unit,
    onHide: (String) -> Unit,
    onAdd: () -> Unit,
    onOpenDisabled: () -> Unit,
) {
    // Null is All
    val choices = listOfNotNull(UPDATES.takeIf { updateCount > 0 }) + null + languages
    ChoiceWords(
        words = choices.map { choice ->
            when (choice) {
                null -> PlaceWord(stringResource(MR.strings.all)) { onSelect(null) }
                UPDATES -> PlaceWord(stringResource(MR.strings.label_recent_updates), count = updateCount) {
                    onSelect(UPDATES.takeIf { it != selected })
                }
                else -> PlaceWord(languageName(choice), onLongClick = { onHide(choice) }.takeIf { !isAllLanguages }) {
                    onSelect(choice.takeIf { it != selected })
                }
            }
        },
        selected = choices.indexOf(selected).takeIf { it >= 0 },
        kind = WordKind.FILTERS,
        before = LookChip(
            label = pluralStringResource(MR.plurals.neiro_browse_disabled_count, disabledCount, disabledCount),
            role = Role.Button,
            onClick = onOpenDisabled,
            icon = MaterialSymbols.RoundedFilled.Error,
            warning = true,
        ).takeIf { disabledCount > 0 },
        after = LookChip(
            label = "",
            role = Role.Button,
            onClick = onAdd,
            icon = MaterialSymbols.Rounded.Add,
            contentDescription = stringResource(
                if (isAllLanguages) MR.strings.neiro_chapters_languages else MR.strings.neiro_browse_add_language,
            ),
        ),
    )
}

/** The pinned sources as large icons in the user's pin order, [columns] per row. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Dock(
    sources: List<Source>,
    columns: Int,
    state: BrowseHomeState,
    actions: BrowseActions,
) {
    Column(
        modifier = Modifier.padding(horizontal = MaterialTheme.padding.small, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        sources.chunked(columns).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { source ->
                    SourceTile(
                        source = source,
                        state = state,
                        onClick = { actions.openSource(source) },
                        onLongClick = { actions.openSheet(SheetTarget.Entry(source.id)) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A source as an icon with its name under it, for the dock and the matches of search. */
@Composable
internal fun SourceTile(
    source: Source,
    state: BrowseHomeState,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
) {
    val pkgName = state.extensionOf[source.id]?.first
    val extension = pkgName?.let { state.loaded[it] }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SourceRowIcon(
            source = source,
            extension = extension,
            step = state.step(pkgName),
            showUpdate = state.needsUpdate(extension),
            size = size,
        )
        Text(
            text = source.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/**
 * A row of the list or of search: one source, an extension with its language codes, or an extension without sources,
 * which opens its sheet.
 */
@Composable
internal fun EntryRow(
    entry: SourceEntry,
    state: BrowseHomeState,
    actions: BrowseActions,
    modifier: Modifier = Modifier,
    highlight: String? = null,
    enabled: Boolean = true,
    extension: Extension.Installed? = entry.pkgName?.let { state.loaded[it] },
) {
    val pkgName = entry.pkgName
    val first = entry.sources.firstOrNull { it.lang == highlight } ?: entry.sources.firstOrNull()
    val step = state.step(pkgName)
    val needsUpdate = state.needsUpdate(extension)
    val openSheet = { actions.openSheet(first?.let { SheetTarget.Entry(it.id) } ?: SheetTarget.Package(pkgName!!)) }
    BrowseListRow(
        title = AnnotatedString(entry.name),
        modifier = modifier,
        enabled = enabled,
        onClick = { if (first != null) actions.openSource(first) else openSheet() },
        onLongClick = openSheet,
        icon = {
            when {
                first != null ->
                    SourceRowIcon(source = first, extension = extension, step = step, showUpdate = needsUpdate)
                extension != null -> ExtensionRowIcon(extension = extension, step = step, showUpdate = needsUpdate)
            }
        },
        subtitle = {
            if (needsUpdate && pkgName in state.refused) {
                SubtitleText(stringResource(MR.strings.neiro_sources_not_allowed), MaterialTheme.colorScheme.error)
                return@BrowseListRow
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    // The store it came from, as its icon only; none for Local or an extension no store signed
                    val store = extension?.store
                    if (store != null) {
                        StoreLabel(store) { EntrySubtitle(entry, extension, first, actions, openSheet) }
                    } else {
                        EntrySubtitle(entry, extension, first, actions, openSheet)
                    }
                }
                extension?.let { ContentWarningPill(it.contentWarning, Modifier.padding(start = 6.dp)) }
            }
        },
        trailing = {
            if (needsUpdate && extension != null) {
                RowButton(text = stringResource(MR.strings.ext_update), onClick = { actions.update(extension) })
            }
        },
    )
}

@Composable
private fun EntrySubtitle(
    entry: SourceEntry,
    extension: Extension.Installed?,
    first: Source?,
    actions: BrowseActions,
    onMore: () -> Unit,
) {
    if (extension is Extension.NotLoaded) {
        val why =
            extension.disabledReason()?.let { stringResource(it.label) } ?: extension.lang?.let { languageName(it) }
        return SubtitleText(why.orEmpty())
    }
    when (entry) {
        is SourceEntry.Single -> SubtitleText(
            if (entry.source.isLocal()) {
                stringResource(MR.strings.neiro_browse_local_summary)
            } else {
                languageName(entry.source.lang)
            },
        )
        is SourceEntry.Multi -> LanguageCodes(
            languages = entry.languages,
            highlighted = first?.lang,
            onClick = { actions.openSource(entry.sourceFor(it)) },
            onMore = onMore,
        )
        is SourceEntry.NoSources -> SubtitleText(
            entry.sameAs?.let { stringResource(MR.strings.neiro_browse_same_source, it) }
                ?: stringResource(MR.strings.neiro_browse_no_sources),
        )
    }
}

@Composable
private fun GetSourcesRow(count: Int, onClick: () -> Unit) {
    BrowseListRow(
        title = AnnotatedString(
            stringResource(MR.strings.neiro_browse_get_sources),
            SpanStyle(color = MaterialTheme.colorScheme.primary),
        ),
        onClick = onClick,
        icon = {
            Surface(
                shape = CircleShape,
                border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.padding(3.dp),
                )
            }
        },
        subtitle = {
            if (count > 0) SubtitleText(pluralStringResource(MR.plurals.neiro_browse_more_in_stores, count, count))
        },
    )
}
