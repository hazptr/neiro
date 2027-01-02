package neiro.uploads

import androidx.compose.runtime.Immutable
import neiro.preview.ChapterLanguageFilter
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Instant

/**
 * Mihon's chapter filters, plus Neiro's: the title's hidden languages ([ChapterLanguageFilter]), then one upload per
 * chapter in that mode, by a [Settings] snapshot. [keepId] (a chapter being opened) is always kept.
 */
object ChapterListFilter {

    /**
     * What the filter reads for one title: its [hiddenLanguages], its uploads [mode] and group [order] (its own or the
     * defaults), and, only for One per chapter, the URLs of its rows kept after the source dropped them ([keptUrls]),
     * its [picks] and which of some chapters are [downloads]. [unmatched] are the URLs of the rows a migration brought,
     * for what leaves the unread ones out ([counted]) and empty for the list, which has them. Equal settings filter alike, so a state holding them changes when they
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
        val downloads: ((List<Chapter>) -> Set<Long>)? = null,
        val locked: TriState = TriState.DISABLED,
        val openedAt: Instant? = null,
        val unmatched: Set<String> = emptySet(),
    ) {
        /** Whether the settings can hide any chapter. */
        val filters: Boolean
            get() = hidesAny(hasCopies = true)

        /** Whether they can hide a chapter of a title, which [hasCopies] when a number was uploaded more than once. */
        fun hidesAny(hasCopies: Boolean): Boolean =
            hiddenLanguages.isNotEmpty() || (hasCopies && mode == ChapterUploads.Mode.ONE_PER_CHAPTER)

        companion object {
            /** The settings of a title in [mode]; [kept] is read only for One per chapter. */
            fun from(
                hiddenLanguages: Set<String>,
                mode: ChapterUploads.Mode,
                order: List<String>,
                picks: List<UploadPick> = emptyList(),
                downloads: ((List<Chapter>) -> Set<Long>)? = null,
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
    class Listed internal constructor(val hidden: Set<Long>, private val copies: Map<Long, ChapterCopies>) {
        /** The other uploads of the shown chapter [id], the next best first; none in All uploads. */
        fun others(id: Long): List<Chapter> = copies[id]?.others.orEmpty()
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

    /** [chapters] without the unread ones a migration brought: those are still to match. */
    fun counted(chapters: List<Chapter>, settings: Settings): List<Chapter> =
        if (settings.unmatched.isEmpty()) chapters else chapters.filter { it.read || it.url !in settings.unmatched }

    /**
     * Those of [chapters] the series is read through by its [settings], [keepId] among them. A read one doesn't stand
     * for a series with every chapter hidden: then there are none. Where the upload shown [isLocked], the next best
     * that isn't stands for it, but not for one the reader picked.
     */
    fun readThrough(
        chapters: List<Chapter>,
        settings: Settings,
        keepId: Long?,
        isLocked: (Chapter) -> Boolean,
    ): List<Chapter> {
        val shown = open(chapters, settings, keepId, isLocked)
        val only = shown.singleOrNull() ?: return shown
        if (!only.read || only.id != keepId) return shown
        return open(chapters, settings, keepId = null, isLocked)
    }

    private fun open(
        chapters: List<Chapter>,
        settings: Settings,
        keepId: Long?,
        isLocked: (Chapter) -> Boolean,
    ): List<Chapter> {
        if (!settings.filters) return chapters
        val listed = list(chapters, settings, keepId)
        val shown = chapters.filter { it.id !in listed.hidden }
        if (shown.none(isLocked)) return shown
        val picked = picked(chapters, settings)
        return shown.map { chapter ->
            if (!isLocked(chapter) || chapter.id in picked) return@map chapter
            listed.others(chapter.id).firstOrNull { !isLocked(it) } ?: chapter
        }
    }

    /** The ids of the uploads the reader picked. */
    private fun picked(chapters: List<Chapter>, settings: Settings): Set<Long> {
        if (settings.picks.isEmpty()) return emptySet()
        val cells = SameChapter.cells(chapters) { it.url in settings.keptUrls }
        val picks = UploadPicks.Lookup(settings.picks, cells)
        return cells.mapNotNullTo(HashSet()) { picks.pick(it)?.id }
    }

    /**
     * How many chapters the list of [chapters] has, of those [counted]: in One per chapter one that is read or bookmarked in any upload is,
     * so which upload shows doesn't matter here.
     */
    fun counts(chapters: List<Chapter>, settings: Settings): ChapterCounts {
        val shown =
            ChapterLanguageFilter.shown(counted(chapters, settings), settings.hiddenLanguages, keepId = null) { it }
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

    /**
     * The uploads that each of [chapters] shown in its language can be read in, by id and itself among them, in either
     * mode. Where the reader picked one each stands for itself alone.
     */
    fun uploads(chapters: List<Chapter>, settings: Settings, keepId: Long?): Map<Long, List<Chapter>> {
        val kept = { chapter: Chapter -> chapter.url in settings.keptUrls }
        val waited = HashSet<Long>()
        if (settings.picks.isNotEmpty()) {
            val cells = SameChapter.cells(chapters, kept)
            val picks = UploadPicks.Lookup(settings.picks, cells)
            cells.filter { picks.pick(it) != null }.forEach { cell -> cell.mapTo(waited) { it.id } }
        }
        val shown = ChapterLanguageFilter.shown(chapters, settings.hiddenLanguages, keepId) { it }
        return SameChapter.cells(shown, kept)
            .flatMap { cell -> cell.map { it.id to if (it.id in waited) listOf(it) else cell } }
            .toMap()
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
            downloaded = { settings.downloads?.invoke(it).orEmpty() },
        ).of(SameChapter.cells(chapters, kept))
    }

    fun <T> apply(items: List<T>, settings: Settings, keepId: Long? = null, chapterOf: (T) -> Chapter): List<T> {
        if (!settings.filters) return items
        val hidden = list(items.map(chapterOf), settings, keepId).hidden
        return if (hidden.isEmpty()) items else items.filterNot { chapterOf(it).id in hidden }
    }
}

/** How many chapters a list has, and how many of them are read and bookmarked. */
@Immutable
data class ChapterCounts(val total: Long, val read: Long, val bookmarked: Long)
