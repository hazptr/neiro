package neiro.track

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.capitalize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.toLowerCase
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.track.SearchResultItemDropDownMenu
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.ui.manga.track.TrackerSearchRoute
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import mihon.presentation.core.util.isTabletUi
import neiro.look.LocalLook
import neiro.look.Look
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.grouped
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.story.Quiet
import neiro.ui.SearchField
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.selectedBackground

/** The search of a tracker from the tracking sheet, in place of Mihon's. */
@Composable
fun EntrySearchScreen(route: TrackerSearchRoute, onBack: () -> Unit, onTracked: () -> Unit) {
    val start = remember(route) { SearchStart(route.serviceId, isChange = route.currentUrl != null) }
    EntrySearchModel(route.mangaId, start, onBack, onTracked)
}

/** The search for the entries of the series [mangaId], in a sheet. */
@Composable
internal fun EntrySearchSheet(
    mangaId: Long,
    start: SearchStart,
    onTracked: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val model = metroViewModel<EntrySearchViewModel>()
    val end = {
        model.end()
        onDismissRequest()
    }
    AdaptiveSheet(onDismissRequest = end) {
        EntrySearchModel(mangaId, start, onBack = end) {
            end()
            onTracked()
        }
    }
}

@Composable
private fun EntrySearchModel(mangaId: Long, start: SearchStart, onBack: () -> Unit, onTracked: () -> Unit) {
    val model = metroViewModel<EntrySearchViewModel>()
    LaunchedEffect(model) { model.start(mangaId, start) }
    val search = model.search
    if (search == null) {
        Box(Modifier.searchSize()) { LoadingScreen() }
        return
    }
    EntrySearchContent(search, onBack) {
        search.track()
        onTracked()
    }
}

/** Phone: the whole height, tablet: 620. */
@Composable
private fun Modifier.searchSize(): Modifier =
    heightIn(max = if (isTabletUi()) 620.dp else Dp.Unspecified)
        .fillMaxHeight()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))

@Composable
internal fun EntrySearchContent(search: EntrySearch, onBack: () -> Unit, onTrack: () -> Unit) {
    val focusManager = LocalFocusManager.current
    val side = search.now
    BoxWithConstraints(Modifier.searchSize()) {
        val half = maxHeight / 2
        Column {
            SearchField(
                query = search.words,
                placeholder = stringResource(MR.strings.action_search_hint),
                onQueryChange = { search.words = it },
                menu = emptyList(),
                focusRequester = remember { FocusRequester() },
                onSearch = search::search,
                onBack = onBack,
                end = { TrackerLogo(side.tracker, 28.dp, Modifier.padding(horizontal = 12.dp)) },
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val results = side.results
                val found = results?.getOrNull()
                when {
                    results == null -> LoadingScreen()
                    found == null -> EmptyScreen(
                        results.exceptionOrNull()?.message ?: stringResource(MR.strings.unknown_error),
                    )
                    found.isEmpty() -> EmptyScreen(MR.strings.no_results_found)
                    else -> key(side) {
                        ScrollbarLazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
                            items(found, key = { it.remote_id }) { entry ->
                                EntryRow(entry, isSelected = side.isSelected(entry), side.isSuggested) {
                                    focusManager.clearFocus()
                                    search.select(entry)
                                }
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(search.sides.size > 1 || search.canTrack) { SearchFoot(search, half, onTrack) }
        }
    }
}

/** Where the entries go: the trackers, and Track. No higher than [half] of the sheet. */
@Composable
private fun SearchFoot(search: EntrySearch, half: Dp, onTrack: () -> Unit) = Column {
    HorizontalDivider(color = lookColors.rule)
    val margin = appLook.margin
    val isAlone = search.sides.size == 1
    val cells = search.sides.map { searchCell(search, it, isAlone) }
    BoxWithConstraints(
        Modifier
            .heightIn(max = half - BUTTON_ROOM)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = margin - CELL_PAD, vertical = 6.dp),
    ) { TrackerCells(cells, maxWidth, pad = CELL_PAD) }
    val canTrack = search.canTrack
    val button = trackButton(search.manga, canTrack) { onTrack() }
    val modifier = Modifier.isUsable(canTrack)
    Box(Modifier.padding(bottom = 12.dp)) {
        if (search.canBePrivate) {
            appLook.buttonBeside({ PrivateEye(search) }, button, modifier)
        } else {
            appLook.mainButton(button, modifier)
        }
    }
}

@Composable
private fun searchCell(search: EntrySearch, side: EntrySearch.Side, isAlone: Boolean): TrackerCell {
    val on = side.found
    val isNow = side === search.now && !isAlone
    val isMarked = search.isMarked(side)
    val state = when {
        side.isAsked -> "\u00A0"
        on != null -> stateOf(side.tracker, on, search.place)
        isNow -> "–"
        else -> stringResource(MR.strings.action_search)
    }
    val said = listOfNotNull(
        side.tracker.name,
        state.takeIf { on != null && !side.isAsked },
        stringResource(MR.strings.action_search).takeIf { on == null && !isNow },
        stringResource(MR.strings.selected).takeIf { isMarked },
        stringResource(MR.strings.neiro_tracking_searched).takeIf { isNow },
    ).joinToString()
    val touch = if (isAlone) {
        Modifier
    } else {
        Modifier
            .clip(MaterialTheme.shapes.medium)
            .selectedBackground(isNow)
            .clickable(role = Role.Button) { search.tap(side) }
            .clearAndSetSemantics {
                contentDescription = said
                role = Role.Button
                onClick {
                    search.tap(side)
                    true
                }
            }
    }
    val isOff = on != null && !isMarked
    return TrackerCell(
        tracker = side.tracker,
        state = state,
        color = when {
            on == null && !isNow -> lookColors.accent
            on == null || isOff -> lookColors.mid
            else -> lookColors.ink
        },
        touch = touch,
        mark = isMarked.takeIf { on?.isThere == true && !isAlone },
        isFaint = isOff,
        isAsked = side.isAsked && on == null,
    )
}

/** Whether new entries are shown to others. */
@Composable
private fun PrivateEye(search: EntrySearch) {
    val isPrivate = search.isPrivate
    val label = stringResource(MR.strings.action_toggle_private_on)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .toggleable(isPrivate, role = Role.Switch) { search.isPrivate = it }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = with(MaterialSymbols.RoundedFilled) { if (isPrivate) VisibilityOff else Visibility },
            contentDescription = null,
            tint = if (isPrivate) lookColors.accent else lookColors.ink,
        )
    }
}

/** An entry that was found; the one selected says all that is known of it. */
@Composable
private fun EntryRow(entry: TrackSearch, isSelected: Boolean, isSuggested: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val small = MaterialTheme.typography.bodySmall
    val lines = if (isSelected) Int.MAX_VALUE else 1
    val suggested = stringResource(MR.strings.neiro_tracking_suggested)
    var isMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectedBackground(isSelected)
            .semantics {
                selected = isSelected
                if (isSelected && isSuggested) stateDescription = suggested
            }
            .combinedClickable(role = Role.RadioButton, onLongClick = { isMenuOpen = true }, onClick = onClick)
            .padding(horizontal = appLook.margin, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = if (isSelected) Alignment.Top else Alignment.CenterVertically,
    ) {
        MangaCover.Book(data = entry.cover_url, modifier = Modifier.width(56.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.title,
                color = lookColors.ink,
                style = appLook.fitted(MaterialTheme.typography.titleMedium, entry.title),
                maxLines = if (isSelected) lines else 2,
                overflow = TextOverflow.Ellipsis,
            )
            val people = (entry.authors + entry.artists).distinct().joinToString()
            if (people.isNotEmpty()) Quiet(people, style = small, maxLines = lines)
            val facts = entryFacts(entry)
            if (facts.isNotEmpty()) {
                Text(facts, color = lookColors.mid, style = small, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val summary = entry.summary.trim()
            if (isSelected && summary.isNotEmpty()) Quiet(summary, style = small, maxLines = 4)
            SearchResultItemDropDownMenu(
                expanded = isMenuOpen,
                onCollapseMenu = { isMenuOpen = false },
                onCopyName = { context.copyToClipboard(entry.title, entry.title) },
                onOpenInBrowser = { if (entry.tracking_url.isNotBlank()) context.openInBrowser(entry.tracking_url) },
            )
        }
    }
}

/** "Manga · 2021 · Finished · 48 chapters"; anything but a comic stands out. */
@Composable
private fun entryFacts(entry: TrackSearch): AnnotatedString {
    val locale = LocalLocale.current
    fun String.asWords() = trim().replace('_', ' ').toLowerCase(locale).capitalize(locale)
    val type = entry.publishing_type.asWords()
    val total = entry.total_chapters.toInt()
    val facts = listOf(
        type,
        // Trackers write the date each in their own way, some without a day or a month
        YEAR.find(entry.start_date)?.value.orEmpty().localDigits(),
        entry.publishing_status.asWords(),
        when {
            total > 0 -> pluralStringResource(
                MR.plurals.manga_num_chapters,
                total,
                grouped(total),
            ).replace(' ', '\u00A0')
            entry.score > 0 -> "★\u00A0${entry.score.toString().removeSuffix(".0").localDigits()}"
            else -> ""
        },
    ).filter { it.isNotEmpty() }.dotted()
    val isOther = type.isNotEmpty() && type.lowercase() !in COMICS
    val weight = if (LocalLook.current == Look.MATERIAL) FontWeight.Medium else FontWeight.Bold
    return buildAnnotatedString {
        append(facts)
        // Right to left the words have marks around them
        val from = facts.indexOf(type)
        if (isOther) addStyle(SpanStyle(color = lookColors.ink, fontWeight = weight), from, from + type.length)
    }
}

private val YEAR = Regex("[0-9]{4}")
private val COMICS = setOf("manga", "manhwa", "manhua")
private val CELL_PAD = 8.dp

/** What Track and the line over the trackers take. */
private val BUTTON_ROOM = 72.dp
