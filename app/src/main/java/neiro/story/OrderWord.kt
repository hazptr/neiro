package neiro.story

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.RadioMenuItem
import eu.kanade.tachiyomi.ui.manga.ChapterList
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Search
import neiro.chapters.ChapterSettings
import neiro.chapters.ChapterSheet
import neiro.chapters.ChapterSheetSection
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.chapters.sortModeLabel
import neiro.library.SeriesKey
import neiro.look.AlertDialog
import neiro.look.LookIcon
import neiro.look.lookColors
import neiro.look.lookIcon
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.abs

/** Whether [manga]'s chapters are listed from your place. */
@Composable
internal fun rememberFromPlace(settings: ChapterSettings, manga: Manga): Boolean {
    val changes = remember(SeriesKey.of(manga), manga.chapterFlags) { settings.fromPlaceChanges(manga) }
    return changes.collectAsState(remember(changes) { settings.isFromPlace(manga) }).value
}

/** Always "Sort": the numbers under it show how the chapters are ordered, its menu says it. */
@Composable
internal fun SortWord(story: Story) {
    val (sheet, actions) = story.sheet
    var isOpen by remember { mutableStateOf(false) }
    var isSorting by rememberSaveable { mutableStateOf(false) }
    val byTime = sheet.sorting != Manga.CHAPTER_SORTING_ALPHABET
    val fromPlace = stringResource(MR.strings.neiro_story_from_place)
    val newest = stringResource(MR.strings.neiro_story_newest)
    val oldest = stringResource(MR.strings.neiro_story_oldest)
    val order = when {
        sheet.fromPlace -> fromPlace
        !byTime -> stringResource(sortModeLabel(sheet.sorting))
        sheet.sortDescending -> newest
        else -> oldest
    }
    Box {
        LineWord(stringResource(MR.strings.action_sort), order, enabled = !story.state.isAnySelected) { isOpen = true }
        ChoiceMenu(
            isOpen = isOpen,
            onDismissRequest = { isOpen = false },
            choices = buildList {
                add(Choice(fromPlace, sheet.fromPlace) { actions.onFromPlace() })
                if (byTime) {
                    add(Choice(newest, !sheet.fromPlace && sheet.sortDescending) { actions.onDirection(true) })
                    add(Choice(oldest, !sheet.fromPlace && !sheet.sortDescending) { actions.onDirection(false) })
                }
                val isOther = !sheet.fromPlace && !byTime
                val other = if (isOther) order else stringResource(MR.strings.neiro_story_other_order)
                add(Choice(other, isOther) { isSorting = true })
            },
        )
    }
    if (isSorting) {
        ChapterSheet(sheet, actions, { isSorting = false }, setOf(ChapterSheetSection.SORT))
    }
}

/** One of a [ChoiceMenu]'s. */
internal class Choice(val text: String, val isOn: Boolean, val onPick: () -> Unit)

/** What a word or line of the page opens to be changed; a pick closes it. */
@Composable
internal fun ChoiceMenu(isOpen: Boolean, onDismissRequest: () -> Unit, choices: List<Choice>) {
    DropdownMenu(expanded = isOpen, onDismissRequest = onDismissRequest) {
        choices.forEach { choice ->
            RadioMenuItem(
                text = { Text(choice.text) },
                isChecked = choice.isOn,
                onClick = {
                    onDismissRequest()
                    choice.onPick()
                },
            )
        }
    }
}

/** Goes to a chapter by its number, in a list too long to scroll through. */
@Composable
internal fun GoToButton(story: Story) {
    if (story.state.processedChapters.size <= LONG_LIST) return
    var isGoing by rememberSaveable { mutableStateOf(false) }
    GoToIcon(enabled = !story.state.isAnySelected) { isGoing = true }
    if (isGoing) {
        GoToChapter(onDismissRequest = { isGoing = false }) { number ->
            isGoing = false
            story.goTo(number)
        }
    }
}

@Composable
internal fun GoToIcon(enabled: Boolean, onClick: () -> Unit) = IconButton(onClick, Modifier.size(48.dp), enabled) {
    Icon(
        lookIcon(LookIcon.SEARCH, MaterialSymbols.Rounded.Search),
        contentDescription = stringResource(MR.strings.neiro_story_go_to),
        modifier = Modifier.size(20.dp),
        tint = if (enabled) lookColors.ink else lookColors.done,
    )
}

@Composable
private fun GoToChapter(onDismissRequest: () -> Unit, onGo: (Double) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val number = text.replace(',', '.').toDoubleOrNull()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.neiro_story_go_to)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.focusRequester(focus),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { number?.let(onGo) }),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
        confirmButton = {
            TextButton(onClick = { number?.let(onGo) }, enabled = number != null) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
    )
}

private const val LONG_LIST = 20

/** Where the chapter nearest to [number] is in [items], null when none has a number. */
internal fun nearest(items: List<ChapterList>, number: Double): Int? = items.withIndex()
    .filter { (_, item) -> item is ChapterList.Item && item.chapter.isRecognizedNumber }
    .minByOrNull { (_, item) -> abs((item as ChapterList.Item).chapter.chapterNumber - number) }?.index
