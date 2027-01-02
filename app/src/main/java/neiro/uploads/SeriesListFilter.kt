package neiro.uploads

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import neiro.chapters.LockedFilterPreferences
import neiro.data.db.NeiroDb
import neiro.details.sourceTitle
import neiro.downloads.KeptChapters
import neiro.downloads.KeptRow
import neiro.library.SeriesKey
import neiro.preview.ChapterLanguagePreferences
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository

/**
 * What a series' chapter list goes by: the one place that makes [ChapterListFilter.Settings] of what the series and the
 * app are set to and of the series' kept rows. Whatever says which chapters a series shows asks here.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesListFilter(
    private val uploads: ChapterUploadsPreferences,
    private val languages: ChapterLanguagePreferences,
    private val lockedFilter: LockedFilterPreferences,
    private val keptChapters: KeptChapters,
    private val downloads: DownloadCache,
    private val mangas: MangaRepository,
) {
    /** [manga]'s settings as they read now, for what lists its chapters. */
    fun of(manga: Manga): ChapterListFilter.Settings = of(manga) { keptChapters.shown(manga) }

    /** As [of], for what counts its chapters or goes on with one: with those still to match. */
    fun counting(manga: Manga): ChapterListFilter.Settings = counting(manga, keptChapters.shown(manga))

    /** [counting] of each of [series] by id, their kept rows read at once. */
    suspend fun counting(series: List<Manga>): Map<Long, ChapterListFilter.Settings> {
        val kept = keptChapters.all()
        return series.associate { manga ->
            manga.id to counting(manga, kept[SeriesKey.of(manga)]?.filterValues { it.hidden == null }.orEmpty())
        }
    }

    private fun counting(manga: Manga, kept: Map<String, KeptRow>): ChapterListFilter.Settings {
        val settings = of(manga) { kept }
        return if (kept.isEmpty()) settings else settings.copy(unmatched = kept.filterValues { it.origin != null }.keys)
    }

    private fun of(manga: Manga, kept: () -> Map<String, KeptRow>) = ChapterListFilter.Settings.from(
        hiddenLanguages = languages.hidden(manga).get(),
        mode = uploads.effectiveMode(manga),
        order = uploads.effectiveOrder(manga),
        picks = uploads.picks(manga).get(),
        downloads = SeriesDownloads(manga.sourceTitle, manga.source, manga.url, downloads),
        kept = { kept().keys },
    ).copy(locked = lockedFilter.filter(manga))

    /** Emits at once and whenever a default or any series' settings may have changed. */
    fun changes(): Flow<Unit> = uploads.changes()

    /** The settings of the series [mangaId], at once and again whenever one changes, for the series screen's state. */
    fun settings(mangaId: Long): Flow<ChapterListFilter.Settings> = flow {
        val manga = mangas.getMangaById(mangaId)
        emitAll(changes().map { of(manga) }.distinctUntilChanged())
    }

    /** The ids of the downloaded ones of [chapters], all [manga]'s. */
    fun downloaded(manga: Manga, chapters: List<Chapter>): Set<Long> =
        SeriesDownloads(manga.sourceTitle, manga.source, manga.url, downloads)(chapters)
}

/** The downloads of the series called [title] in [source]. Equal for one series, as [ChapterListFilter.Settings] are. */
private data class SeriesDownloads(val title: String, val source: Long, val url: String, val cache: DownloadCache) :
    (List<Chapter>) -> Set<Long> {
    override fun invoke(chapters: List<Chapter>): Set<Long> =
        cache.getDownloadedChapterIds(chapters, title, source, url)
}

/** What asks [SeriesListFilter], and knows nothing of the app. */
@BindingContainer
@ContributesTo(AppScope::class)
object SeriesListBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun providesShownUploads(
        lists: SeriesListFilter,
        mangas: MangaRepository,
        chapters: ChapterRepository,
        db: NeiroDb,
    ): ShownUploads = ShownUploads(lists::of, lists.changes(), mangas, chapters, db)

    @Provides
    @SingleIn(AppScope::class)
    fun providesChapterListCounts(
        lists: SeriesListFilter,
        shown: ShownUploads,
        mangas: MangaRepository,
    ): ChapterListCounts = ChapterListCounts(lists::counting, lists.changes(), shown, mangas, Dispatchers.Default)
}
