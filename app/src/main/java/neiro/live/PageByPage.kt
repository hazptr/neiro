package neiro.live

import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.model.readingMode
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.flow.Flow
import neiro.home.SavedPages
import neiro.reader.AutomaticMode
import tachiyomi.domain.manga.model.Manga

/** Which series are read page by page. Of a long strip one page alone tells nothing, so none is shown or fetched. */
@Inject
class PageByPage(
    private val preferences: ReaderPreferences,
    private val automatic: AutomaticMode,
    private val saved: SavedPages,
) {

    /** Emits the mode of series without their own, now and when it changes. */
    val changes: Flow<Any> get() = automatic.changes

    /** By the mode the reader opens [manga] in; without one of its own, not when it was left in a strip. */
    fun isPaged(manga: Manga): Boolean {
        val own = manga.readingMode.toInt()
        if (own != ReadingMode.DEFAULT.flagValue) return ReadingMode.isPagerType(own)
        automatic.of(manga)?.let { return ReadingMode.isPagerType(it.flagValue) }
        return manga.id !in saved.strips && ReadingMode.isPagerType(preferences.defaultReadingMode.get())
    }
}
