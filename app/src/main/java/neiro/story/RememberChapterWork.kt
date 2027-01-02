package neiro.story

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import neiro.downloads.rememberNotOnSource
import neiro.look.appLocale

/** The newest [ChapterWork] for [state], the last one while that is worked out; null until there is one. */
@Composable
fun rememberChapterWork(state: MangaViewModel.State): ChapterWork? {
    if (state !is MangaViewModel.State.Success) return null
    val model = storyOf(state.manga.id)
    val input = rememberNotOnSource(state.manga)?.let { kept ->
        ChapterInput(
            state = state,
            stand = model.stand,
            kept = kept,
            fromPlace = rememberFromPlace(model.chapterSettings, state.manga),
            locale = appLocale(),
        )
    }
    // Without knowing where the series stands the chapters would be in another order at first
    val isKnown = model.isKnown
    SideEffect { if (isKnown && input != null) model.workOn(input) }
    return model.work
}
