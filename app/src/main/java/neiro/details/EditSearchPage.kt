package neiro.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import neiro.track.MatchResults
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The search for a series no tracker leads to: a tap on an entry loads what MangaBaka says of it. */
@Composable
internal fun EditSearchPage(form: EditForm) {
    val search = form.draft.search
    val words = search?.words ?: TypedField.TITLE.shown(form.series)
    LaunchedEffect(form.session.id) { if (search == null) form.actions.search(words) }
    MatchResults(
        state = search,
        words = words,
        pickLabel = stringResource(MR.strings.neiro_edit_load),
        onSearch = form.actions::search,
        onRetry = { form.actions.search(words) },
        onPick = { match, _ ->
            match.ids[MangaTracker.MangaBaka]?.toLongOrNull()?.let(form.actions::load)
            form.open(EditPage.MAIN)
        },
    )
}
