package neiro.story

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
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
import neiro.chapters.ChapterSheet
import neiro.chapters.ChapterSheetSection
import neiro.chapters.sortModeLabel
import neiro.library.SeriesKey
import neiro.look.LookIcon
import neiro.look.lookIcon
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.abs

/** Whether [manga]'s chapters are listed from your place. */
@Composable
internal fun rememberFromPlace(manga: Manga): Boolean {
    val preferences = ChapterOrderPreferences.instance
    val changes = remember(SeriesKey.of(manga), manga.chapterFlags) { preferences.changes(manga) }
    return changes.collectAsState(remember(changes) { preferences.isFromPlace(manga) }).value
}

/** "From 63": how the chapters are ordered, and the way to change that. */
@Composable
internal fun OrderWord(story: Story) {
    val (sheet, actions) = story.sheet
    var isOpen by remember { mutableStateOf(false) }
    var isSorting by rememberSaveable { mutableStateOf(false) }
    val place = story.model.stand?.chapter?.takeIf { story.list.here == it.id }?.let(::numberOf)
    val byTime = sheet.sorting != Manga.CHAPTER_SORTING_ALPHABET
    val newest = stringResource(MR.strings.neiro_story_newest)
    val oldest = stringResource(MR.strings.neiro_story_oldest)
    Box {
        Word(
            text = when {
                sheet.fromPlace && place != null -> stringResource(MR.strings.neiro_story_from, place)
                sheet.fromPlace -> stringResource(MR.strings.action_sort)
                !byTime -> stringResource(sortModeLabel(sheet.sorting))
                sheet.sortDescending -> newest
                else -> oldest
            },
            enabled = !story.state.isAnySelected,
            onClick = { isOpen = true },
        )
        ChoiceMenu(
            isOpen = isOpen,
            onDismissRequest = { isOpen = false },
            choices = buildList {
                val fromPlace = stringResource(MR.strings.neiro_story_from_place)
                add(Choice(fromPlace, sheet.fromPlace) { actions.onFromPlace() })
                if (byTime) {
                    add(Choice(newest, !sheet.fromPlace && sheet.sortDescending) { actions.onDirection(true) })
                    add(Choice(oldest, !sheet.fromPlace && !sheet.sortDescending) { actions.onDirection(false) })
                }
                val other = stringResource(MR.strings.neiro_story_other_order)
                add(Choice(other, !sheet.fromPlace && !byTime) { isSorting = true })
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
    IconButton(onClick = { isGoing = true }, enabled = !story.state.isAnySelected) {
        Icon(
            lookIcon(LookIcon.SEARCH, MaterialSymbols.Rounded.Search),
            contentDescription = stringResource(MR.strings.neiro_story_go_to),
            modifier = Modifier.size(20.dp),
        )
    }
    if (isGoing) {
        GoToChapter(onDismissRequest = { isGoing = false }) { number ->
            isGoing = false
            story.goTo(number)
        }
    }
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
