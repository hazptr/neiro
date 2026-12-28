package neiro.uploads

import android.app.Application
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import mihon.core.metro.metroGraph
import neiro.chapters.LockedFilterPreferences
import neiro.downloads.NotOnSource
import neiro.preview.ChapterLanguageFilter
import neiro.preview.ChapterLanguagePreferences
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Instant

/**
 * Mihon's chapter filters, plus Neiro's: the title's hidden languages ([ChapterLanguageFilter]), then one upload per
 * chapter in that mode, by a [Settings] snapshot. [keepId] (a chapter being opened) is always kept.
 */
object ChapterListFilter {

    /**
     * What the filter reads for one title: its [hiddenLanguages], its uploads [mode] and group [order] (its own or the
     * defaults), and, only for One per chapter, the URLs of its rows kept after the source dropped them ([keptUrls]),
     * its [picks] and where its [downloads] are. Equal settings filter alike, so a state holding them changes when they
     * do. The Locked filter is one of Mihon's kind, applied after these and in no count: [locked] and when a chapter last
     * opened under it ([openedAt]) are here for such a state alone.
     */
    @Immutable
    data class Settings(
        val hiddenLanguages: Set<String>,
        val mode: ChapterUploads.Mode,
        val order: List<String>,
        val keptUrls: Set<String>,
        val picks: List<UploadPick> = emptyList(),
        val downloads: SeriesDownloads? = null,
        val locked: TriState = TriState.DISABLED,
        val openedAt: Instant? = null,
    ) {
        /** Whether the settings can hide any chapter. */
        val filters: Boolean
            get() = hidesAny(hasCopies = true)

        /** Whether they can hide a chapter of a title, which [hasCopies] when a number was uploaded more than once. */
        fun hidesAny(hasCopies: Boolean): Boolean =
            hiddenLanguages.isNotEmpty() || (hasCopies && mode == ChapterUploads.Mode.ONE_PER_CHAPTER)

        companion object {
            /** [manga]'s settings as they read now. */
            fun of(manga: Manga): Settings {
                val uploads = ChapterUploadsPreferences.instance
                return from(
                    hiddenLanguages = ChapterLanguagePreferences.instance.hidden(manga).get(),
                    mode = uploads.effectiveMode(manga),
                    order = uploads.effectiveOrder(manga),
                    picks = uploads.picks(manga).get(),
                    downloads = SeriesDownloads.of(manga),
                    kept = { NotOnSource.kept(manga).keys },
                ).copy(locked = LockedFilterPreferences.instance.filter(manga))
            }

            /** The settings of a title in [mode]; [kept] is read only for One per chapter. */
            fun from(
                hiddenLanguages: Set<String>,
                mode: ChapterUploads.Mode,
                order: List<String>,
                picks: List<UploadPick> = emptyList(),
                downloads: SeriesDownloads? = null,
                kept: () -> Set<String>,
            ): Settings {
                val one = mode == ChapterUploads.Mode.ONE_PER_CHAPTER
                return Settings(
                    hiddenLanguages = hiddenLanguages,
                    mode = mode,
                    order = order,
                    keptUrls = if (one) kept() else emptySet(),
                    picks = if (one) picks else emptyList(),
                    downloads = downloads.takeIf { one },
                )
            }
        }
    }

    /** What a list shows of its chapters: all but the [hidden] ids. */
    @Immutable
    class Listed internal constructor(
        val hidden: Set<Long>,
        private val copies: Map<Long, ChapterCopies>,
    ) {
        /** The other uploads of the shown chapter [id], the next best first; none in All uploads. */
        fun others(id: Long): List<Chapter> = copies[id]?.others.orEmpty()

        /** The shown ones of [items], each through [withOthers] when its chapter has other uploads. */
        fun <T> of(items: Sequence<T>, id: (T) -> Long, withOthers: (T, List<Chapter>) -> T): Sequence<T> = items
            .filter { id(it) !in hidden }
            .map { item -> others(id(item)).let { if (it.isEmpty()) item else withOthers(item, it) } }
    }

    /** What the list of [chapters] shows by [settings]. */
    fun list(chapters: List<Chapter>, settings: Settings, keepId: Long? = null): Listed {
        val shown = ChapterLanguageFilter.shown(chapters, settings.hiddenLanguages, keepId) { it }
        val hidden = HashSet<Long>()
        if (shown.size < chapters.size) {
            chapters.mapTo(hidden) { it.id }
            shown.forEach { hidden -= it.id }
        }
        if (settings.mode != ChapterUploads.Mode.ONE_PER_CHAPTER) return Listed(hidden, emptyMap())
        val copies = copies(shown, settings, keepId).filter { it.others.isNotEmpty() }
        copies.forEach { copy -> copy.others.mapTo(hidden) { it.id } }
        return Listed(hidden, copies.associateBy { it.shown.id })
    }

    /**
     * How many chapters the list of [chapters] has: in One per chapter one that is read or bookmarked in any upload is,
     * so which upload shows doesn't matter here.
     */
    fun counts(chapters: List<Chapter>, settings: Settings): ChapterCounts {
        val shown = ChapterLanguageFilter.shown(chapters, settings.hiddenLanguages, keepId = null) { it }
        val cells = if (settings.mode == ChapterUploads.Mode.ONE_PER_CHAPTER) {
            SameChapter.cells(shown) { it.url in settings.keptUrls }
        } else {
            shown.map(::listOf)
        }
        return ChapterCounts(
            total = cells.size.toLong(),
            read = cells.count { cell -> cell.any { it.read } }.toLong(),
            bookmarked = cells.count { cell -> cell.any { it.bookmark } }.toLong(),
        )
    }

    /** The upload the reader picked for the chapter that [id], one of [chapters], is an upload of; null without. */
    fun picked(chapters: List<Chapter>, settings: Settings, id: Long): Chapter? {
        if (settings.picks.isEmpty()) return null
        val cells = SameChapter.cells(chapters) { it.url in settings.keptUrls }
        val cell = cells.firstOrNull { cell -> cell.any { it.id == id } } ?: return null
        return UploadPicks.Lookup(settings.picks, cells).pick(cell)
    }

    /** The other uploads of the chapter [id], one of [chapters], in either mode: the next best first. */
    fun others(chapters: List<Chapter>, settings: Settings, id: Long): List<Chapter> =
        copies(ChapterLanguageFilter.shown(chapters, settings.hiddenLanguages, id) { it }, settings, id)
            .firstOrNull { it.shown.id == id }?.others.orEmpty()

    private fun copies(chapters: List<Chapter>, settings: Settings, keepId: Long?): List<ChapterCopies> {
        val kept = { chapter: Chapter -> chapter.url in settings.keptUrls }
        return UploadChoice(
            order = settings.order,
            picks = settings.picks,
            keepId = keepId,
            kept = kept,
            downloaded = { settings.downloads?.of(it).orEmpty() },
        ).of(SameChapter.cells(chapters, kept))
    }

    fun <T> apply(items: List<T>, settings: Settings, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> {
        if (!settings.filters) return items
        val hidden = list(items.map(chapterOf), settings, keepId).hidden
        return if (hidden.isEmpty()) items else items.filterNot { chapterOf(it).id in hidden }
    }

    /** [apply] by [manga]'s settings as they read now ([Settings.of]), for callers without a snapshot. */
    fun <T> apply(items: List<T>, manga: Manga, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> =
        apply(items, Settings.of(manga), keepId, chapterOf)

    fun <T> apply(items: Sequence<T>, manga: Manga, chapterOf: (T) -> Chapter): Sequence<T> =
        apply(items.toList(), Settings.of(manga), chapterOf = chapterOf).asSequence()

    /**
     * The series [mangaId]'s [Settings], at once and again whenever one changes (its languages, mode, group order and
     * picks, the default mode and preferred groups), for the series screen's state.
     */
    fun settings(mangaId: Long): Flow<Settings> = flow {
        val manga = Injekt.get<Application>().metroGraph<ChapterUploadsGraph>().mangaRepository.getMangaById(mangaId)
        emitAll(ChapterUploadsPreferences.instance.changes().map { Settings.of(manga) }.distinctUntilChanged())
    }
}
