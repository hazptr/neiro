package neiro.details

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.chapters.ChoiceRow
import neiro.look.appLook
import neiro.preview.appLocale
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** A language for [field]: the source's, none, or any other. */
@Composable
internal fun EditLanguagePage(form: EditForm, field: OneField<String>, onWriting: (Boolean) -> Unit) = Column {
    val locale = appLocale()
    val given = field.given(form.series.given)
    val shown = field.shown(form.series)
    val focus = LocalFocusManager.current
    var text by remember(form.session.id) { mutableStateOf("") }
    var languages by remember { mutableStateOf<List<EditLanguage>?>(null) }
    val source = stringResource(MR.strings.neiro_chapters_source)
    val none = stringResource(MR.strings.none)
    LaunchedEffect(locale, given, shown) {
        languages = withContext(Dispatchers.Default) { EditLanguage.all(locale, listOf(given, shown)) }
    }

    TopField(
        text = text,
        placeholder = stringResource(MR.strings.neiro_browse_find_language),
        onText = { text = it },
        keyAction = form.keyAction,
        onKey = { form.goOn() },
        onFocus = onWriting,
    )
    val rows = remember(languages, text, given, shown, source, none) {
        languages?.let { EditLanguage.rows(it, given, shown, source, none).filter { row -> row.has(text) } }.orEmpty()
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 12.dp)) {
        items(rows, key = { it.tag }) { row ->
            ChoiceRow(
                selected = row.tag == shown,
                title = row.name,
                subtitle = row.note,
                onClick = {
                    form.actions.picked { field.set(it, row.tag) }
                    form.goOn { form.open(EditPage.MORE) }
                },
                modifier = Modifier.padding(horizontal = appLook.margin, vertical = 6.dp),
            )
        }
    }
}
