package neiro.reader

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/**
 * Loads the first pages of [next] once its list is there, but only while no page of the chapter being read, [after], is
 * missing. Goes on until it is cancelled, as he may go back to one that failed.
 */
internal suspend fun loadStartOf(next: ReaderChapter, after: ReaderChapter) {
    next.stateFlow.first { it is ReaderChapter.State.Loaded }
    val loader = next.pageLoader as? HttpPageLoader ?: return
    // Any other loader has its pages on the device, and loads one once it's shown
    if (after.pageLoader !is HttpPageLoader) return loader.loadStart()
    combine(after.pages.orEmpty().map { it.statusFlow }) { pages ->
        pages.all { it == Page.State.Ready || it is Page.State.Error }
    }
        .distinctUntilChanged()
        .collect { isIn -> if (isIn) loader.loadStart() else loader.stopStart() }
}
