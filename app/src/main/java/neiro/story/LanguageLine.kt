package neiro.story

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.ArrowDropDown
import neiro.chapters.ChapterSheet
import neiro.chapters.ChapterSheetSection
import neiro.chapters.ChapterSheetState
import neiro.chapters.only
import neiro.look.Quiet
import neiro.look.grouped
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** "English · 5 hidden ▾": the languages listed, and the way to change that. */
@Composable
internal fun LanguageLine(story: Story) {
    val (sheet, actions) = story.sheet
    var isOpen by remember { mutableStateOf(false) }
    var isSeveral by rememberSaveable { mutableStateOf(false) }
    val all = stringResource(MR.strings.neiro_browse_all_languages)
    val title = stringResource(MR.strings.neiro_chapters_languages)
    val hidden = sheet.languagesHidden
    val (name, count) =
        sheet.languageWords(all, title, pluralStringResource(MR.plurals.neiro_languages_hidden, hidden, hidden))
    val said = listOf(title, name, count).distinct().joinToString(", ")
    OpeningLine(story, { isOpen = true }, Modifier.semantics { contentDescription = said }) {
        LineName(name, Modifier.weight(1f, fill = false))
        Quiet(" · $count")
        Icon(MaterialSymbols.Rounded.ArrowDropDown, null, Modifier.size(18.dp), tint = lookColors.mid)
        val shown = sheet.shownLanguages
        val keys = sheet.languages.map { it.first.key }
        ChoiceMenu(
            isOpen = isOpen,
            onDismissRequest = { isOpen = false },
            choices = buildList {
                add(Choice(all, hidden == 0) { actions.onLanguagesHidden(emptySet()) })
                sheet.languages.forEach { language ->
                    val (key) = language.first
                    add(
                        Choice(language.second, hidden > 0 && shown == listOf(language)) {
                            actions.onLanguagesHidden(only(keys, sheet.hiddenLanguages, key))
                        },
                    )
                }
                if (keys.size > 2) {
                    val several = stringResource(MR.strings.neiro_languages_several)
                    add(Choice(several, hidden > 0 && shown.size != 1) { isSeveral = true })
                }
            },
        )
    }
    if (isSeveral) {
        ChapterSheet(sheet, actions, { isSeveral = false }, setOf(ChapterSheetSection.LANGUAGES))
    }
}

/** What the line says: the languages shown, [none] without one, and how many there are; [hidden] while some are. */
internal fun ChapterSheetState.languageWords(all: String, none: String, hidden: String): Pair<String, String> =
    if (languagesHidden == 0) {
        all to grouped(languages.size)
    } else {
        shownLanguages.joinToString(", ") { it.second }.ifEmpty { none } to hidden
    }
