package neiro.track

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.capitalize
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.toLowerCase
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.track.SearchResultItemDropDownMenu
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import mihon.presentation.core.util.isTabletUi
import neiro.look.MainButton
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.localDigits
import neiro.look.lookColors
import neiro.story.Quiet
import neiro.ui.SearchField
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.selectedBackground

/** The search of [tracker], in place of Mihon's of the same name: a tap picks an entry, the buttons track it. */
@Composable
fun TrackerSearch(
    state: TextFieldState,
    onDispatchQuery: () -> Unit,
    queryResult: Result<List<TrackSearch>>?,
    selected: TrackSearch?,
    onSelectedChange: (TrackSearch) -> Unit,
    onConfirmSelection: (private: Boolean) -> Unit,
    onDismissRequest: () -> Unit,
    supportsPrivateTracking: Boolean,
    tracker: Tracker,
) {
    val focusManager = LocalFocusManager.current
    Column(
        Modifier
            .heightIn(max = if (isTabletUi()) 620.dp else Dp.Unspecified)
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
    ) {
        SearchField(
            query = state.text.toString(),
            placeholder = stringResource(MR.strings.action_search_hint),
            onQueryChange = state::setTextAndPlaceCursorAtEnd,
            menu = emptyList(),
            focusRequester = remember { FocusRequester() },
            onSearch = onDispatchQuery,
            onBack = onDismissRequest,
            end = { TrackerLogo(tracker, 28.dp, Modifier.padding(horizontal = 12.dp)) },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val found = queryResult?.getOrNull()
            when {
                queryResult == null -> LoadingScreen()
                found == null -> EmptyScreen(
                    queryResult.exceptionOrNull()?.message ?: stringResource(MR.strings.unknown_error),
                )
                found.isEmpty() -> EmptyScreen(MR.strings.no_results_found)
                else -> ScrollbarLazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(found, key = { it.remote_id }) { entry ->
                        EntryRow(entry, isSelected = entry == selected) {
                            focusManager.clearFocus()
                            onSelectedChange(entry)
                        }
                    }
                }
            }
        }
        AnimatedVisibility(selected != null) {
            Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                val look = appLook
                val colors = lookColors
                val track = stringResource(MR.strings.action_track)
                look.mainButton(
                    MainButton(track, null, track, colors.accent, colors.onAccent, { onConfirmSelection(false) }),
                    Modifier,
                )
                if (supportsPrivateTracking) {
                    val privately = stringResource(MR.strings.action_toggle_private_on)
                    look.secondButton(
                        MainButton(
                            label = privately,
                            number = null,
                            together = privately,
                            container = look.secondGround,
                            content = colors.ink,
                            onClick = { onConfirmSelection(true) },
                            leading = {
                                Icon(
                                    MaterialSymbols.RoundedFilled.VisibilityOff,
                                    null,
                                    Modifier.size(20.dp),
                                    colors.ink,
                                )
                            },
                        ),
                        Modifier,
                    )
                }
            }
        }
    }
}

/** An entry that was found; the one selected says all that is known of it. */
@Composable
private fun EntryRow(entry: TrackSearch, isSelected: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val small = MaterialTheme.typography.bodySmall
    val lines = if (isSelected) Int.MAX_VALUE else 1
    var isMenuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectedBackground(isSelected)
            .semantics { selected = isSelected }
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
            if (facts.isNotEmpty()) Quiet(facts, style = small, maxLines = if (isSelected) lines else 2)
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

/** "Manga · 2021 · Finished · ★ 8.1" */
@Composable
private fun entryFacts(entry: TrackSearch): String {
    val locale = LocalLocale.current
    fun String.asWords() = trim().replace('_', ' ').toLowerCase(locale).capitalize(locale)
    return listOf(
        entry.publishing_type.asWords(),
        // Trackers write the date each in their own way, some without a day or a month
        YEAR.find(entry.start_date)?.value.orEmpty().localDigits(),
        entry.publishing_status.asWords(),
        if (entry.score > 0) "★\u00A0${entry.score.toString().removeSuffix(".0").localDigits()}" else "",
    ).filter { it.isNotEmpty() }.dotted()
}

private val YEAR = Regex("[0-9]{4}")
