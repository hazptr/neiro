package neiro.uploads

import android.app.Application
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import mihon.core.metro.metroGraph
import neiro.chapters.LockedFilterPreferences
import neiro.downloads.NotOnSource
import neiro.preview.ChapterLanguagePreferences
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** [ChapterListFilter] by what a series is set to, for callers without a snapshot of it. */
object SeriesListFilter {

    /** [manga]'s settings as they read now. */
    fun of(manga: Manga): ChapterListFilter.Settings {
        val uploads = ChapterUploadsPreferences.instance
        return ChapterListFilter.Settings.from(
            hiddenLanguages = ChapterLanguagePreferences.instance.hidden(manga).get(),
            mode = uploads.effectiveMode(manga),
            order = uploads.effectiveOrder(manga),
            picks = uploads.picks(manga).get(),
            downloads = SeriesDownloads.of(manga),
            kept = { NotOnSource.kept(manga).keys },
        ).copy(locked = LockedFilterPreferences.instance.filter(manga))
    }

    /** [ChapterListFilter.apply] by [manga]'s settings as they read now. */
    fun <T> apply(items: List<T>, manga: Manga, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> =
        ChapterListFilter.apply(items, of(manga), keepId, chapterOf)

    fun <T> apply(items: Sequence<T>, manga: Manga, chapterOf: (T) -> Chapter): Sequence<T> =
        apply(items.toList(), manga, chapterOf = chapterOf).asSequence()

    /**
     * The series [mangaId]'s settings, at once and again whenever one changes (its languages, mode, group order and
     * picks, the default mode and preferred groups), for the series screen's state.
     */
    fun settings(mangaId: Long): Flow<ChapterListFilter.Settings> = flow {
        val manga = Injekt.get<Application>().metroGraph<ChapterUploadsGraph>().mangaRepository.getMangaById(mangaId)
        emitAll(ChapterUploadsPreferences.instance.changes().map { of(manga) }.distinctUntilChanged())
    }
}
