package neiro.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.TabbedDialogPaddings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Translate
import neiro.series.SeriesKey
import neiro.uploads.ChapterUploadsGraph
import neiro.uploads.refreshChapterList
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.components.RadioItem
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active

/** The chapter settings' Display tab: how [manga]'s chapter rows name their language. */
@Composable
fun ChapterLanguageDisplayItems(manga: Manga?) {
    manga ?: return
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val display = rememberChapterLanguageDisplay(manga)
    HeadingItem(MR.strings.neiro_chapter_language)
    listOf(
        MR.strings.neiro_chapter_language_name to ChapterLanguageDisplay.NAME,
        MR.strings.neiro_chapter_language_code to ChapterLanguageDisplay.CODE,
        MR.strings.neiro_chapter_language_hidden to ChapterLanguageDisplay.HIDDEN,
    ).forEach { (label, value) ->
        RadioItem(
            label = stringResource(label),
            selected = display == value,
            onClick = { preferences.setDisplay(manga, value) },
        )
    }
}

/**
 * The chapter settings' Filter tab: the Language row under Scanlator, while [ChapterLanguageFilter.offered], opening
 * the languages to hide.
 */
@Composable
fun ChapterLanguageFilterItem(manga: Manga?) {
    manga ?: return
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ChapterUploadsGraph>() }
    val preferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val key = SeriesKey.of(manga)
    val languages by produceState<List<ChapterLanguage>?>(null, manga.id) {
        value = withContext(Dispatchers.IO) {
            ChapterLanguageFilter.languages(graph.chapterRepository.getChapterByMangaId(manga.id))
        }
    }
    val hiddenPreference = remember(key) { preferences.hidden(manga) }
    val hidden by remember(key) { hiddenPreference.changes() }.collectAsState(hiddenPreference.get())
    var showDialog by rememberSaveable { mutableStateOf(false) }
    val listed = languages ?: return
    if (!ChapterLanguageFilter.offered(listed, hidden)) return

    Row(
        modifier = Modifier
            .clickable { showDialog = true }
            .fillMaxWidth()
            .padding(horizontal = TabbedDialogPaddings.Horizontal, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Translate,
            contentDescription = null,
            tint = if (listed.any { it.key in hidden }) {
                MaterialTheme.colorScheme.active
            } else {
                LocalContentColor.current
            },
        )
        Text(
            text = stringResource(MR.strings.neiro_chapter_language),
            style = MaterialTheme.typography.bodyMedium,
        )
    }

    if (showDialog) {
        ChapterLanguageFilterDialog(
            languages = listed,
            hidden = hidden,
            onDismissRequest = { showDialog = false },
            onConfirm = {
                hiddenPreference.set(it)
                refreshChapterList(graph, manga)
            },
        )
    }
}

/** The series' [languages], each checked unless [hidden]; [onConfirm] gets the unchecked ones' keys. */
@Composable
private fun ChapterLanguageFilterDialog(
    languages: List<ChapterLanguage>,
    hidden: Set<String>,
    onDismissRequest: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    val locale = appLocale()
    val rows = remember(languages, locale) { ChapterLanguageFilter.labels(languages) { languageName(it, locale) } }
    val unchecked = remember(languages, hidden) {
        languages.map { it.key }.filter { it in hidden }.toMutableStateList()
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(MR.strings.neiro_chapter_language)) },
        text = {
            Box {
                val state = rememberLazyListState()
                LazyColumn(state = state) {
                    items(rows, key = { it.first.key }) { (language, label) ->
                        LabeledCheckbox(
                            label = label,
                            checked = language.key !in unchecked,
                            onCheckedChange = { checked ->
                                if (checked) unchecked.remove(language.key) else unchecked.add(language.key)
                            },
                        )
                    }
                }
                if (state.canScrollBackward) HorizontalDivider(modifier = Modifier.align(Alignment.TopCenter))
                if (state.canScrollForward) HorizontalDivider(modifier = Modifier.align(Alignment.BottomCenter))
            }
        },
        confirmButton = {
            FlowRow {
                if (unchecked.isNotEmpty()) {
                    TextButton(onClick = unchecked::clear) {
                        Text(text = stringResource(MR.strings.action_reset))
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissRequest) {
                    Text(text = stringResource(MR.strings.action_cancel))
                }
                TextButton(
                    onClick = {
                        onConfirm(unchecked.toSet())
                        onDismissRequest()
                    },
                ) {
                    Text(text = stringResource(MR.strings.action_ok))
                }
            }
        },
    )
}
