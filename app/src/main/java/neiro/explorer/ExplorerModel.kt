package neiro.explorer

import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.downloads.FileEntry
import neiro.downloads.FolderRef
import neiro.downloads.KeptRow
import neiro.downloads.Known
import neiro.match.isUnmatched
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/** A series folder's status in the downloads explorer, the first that applies, in this order. */
enum class ExplorerStatus {
    /** No installed source and no source the database knows has this source folder's name. */
    UNKNOWN_SOURCE,

    /** Only a source whose extension is gone (a stub) has it. */
    SOURCE_REMOVED,

    /** The source is installed, and no library series of it has this folder. */
    NOT_IN_LIBRARY,

    /** A library series with a migrated row that has its download ([isUnmatched]). */
    UNMATCHED,

    /** A library series with a downloaded chapter its source no longer lists. */
    NOT_ON_SOURCE,

    /** A library series, every download one of its listed chapters. */
    NONE,
    ;

    /** Downloads no library series reads: they open only through To Local. */
    val orphan: Boolean get() = this <= NOT_IN_LIBRARY
}

/** How the app knows a source folder's source. */
enum class SourceState { INSTALLED, STUB, UNKNOWN }

/**
 * One downloaded chapter in a series folder: its entry [file] (as on disk, `.cbz` included when known, else as the
 * download index names it), the database [chapter] whose download it is (null: a file no chapter finds), its [status]
 * ([ExplorerStatus.UNMATCHED], [ExplorerStatus.NOT_ON_SOURCE] or [ExplorerStatus.NONE]) and its size in [bytes], -1
 * while unknown. [leaves]: a kept row ("Not on source" or "From X", in the library or not), whose row a delete takes
 * along with its read state and history.
 */
data class ExplorerChapter(
    val file: String,
    val chapter: Chapter?,
    val status: ExplorerStatus,
    val bytes: Long,
    val leaves: Boolean = false,
    /** Null unless it may be one of several chapters: then [Known.LEFT] in it once the user doesn't want to be asked. */
    val unclear: FileEntry? = null,
) {
    /** What the list shows: the chapter's name, else the file's without `.cbz`. */
    val title: String get() = chapter?.name ?: file.removeSuffix(".cbz")
}

/**
 * A series folder with downloads: [ref] by name, the [title] to show (the series' title, else the folder's name), its
 * [sourceName], how the app knows its [source], the database [manga] it belongs to (null: none) and its [chapters].
 */
data class ExplorerSeries(
    val ref: FolderRef,
    val title: String,
    val sourceName: String,
    val source: SourceState,
    val manga: Manga?,
    val status: ExplorerStatus,
    val chapters: List<ExplorerChapter>,
) {
    /** What the list and its selection know it by: several series may have a row for one folder. */
    val key: String get() = "${ref.source}/${ref.series}/${manga?.id ?: ""}"

    /** The known sizes added up. */
    val bytes: Long = chapters.sumOf { it.bytes.coerceAtLeast(0) }

    /** Every chapter's size is known. */
    val sizeKnown: Boolean = chapters.all { it.bytes >= 0 }

    /** The series reads in the app: in the library, with its source installed. */
    val opens: Boolean get() = !status.orphan && manga != null
}

/**
 * A chapter of [manga] an unclear file may be, whether it [isDownloaded] already, and the numbered chapter [before] it in
 * the series, of another number than its own.
 */
data class UnclearChoice(
    val manga: Manga,
    val chapter: Chapter,
    val isDownloaded: Boolean,
    val before: Chapter? = null,
)

/** The explorer's sort orders. */
enum class ExplorerSort { SIZE, NAME }

/** The explorer's rules, pure: statuses, order and filters. */
object ExplorerModel {

    /** A chapter's status: Unmatched, Not on source, or none, from its series' shown kept rows [kept]. */
    fun chapterStatus(chapter: Chapter?, kept: Map<String, KeptRow>): ExplorerStatus = when {
        chapter == null -> ExplorerStatus.NONE
        isUnmatched(chapter, kept, downloaded = true) -> ExplorerStatus.UNMATCHED
        kept[chapter.url]?.let { it.origin == null } == true -> ExplorerStatus.NOT_ON_SOURCE
        else -> ExplorerStatus.NONE
    }

    /** A series folder's status: how its [source] is known, the database series [manga], and its [chapters]. */
    fun status(source: SourceState, manga: Manga?, chapters: List<ExplorerChapter>): ExplorerStatus = when {
        source == SourceState.UNKNOWN -> ExplorerStatus.UNKNOWN_SOURCE
        source == SourceState.STUB -> ExplorerStatus.SOURCE_REMOVED
        manga == null || !manga.favorite -> ExplorerStatus.NOT_IN_LIBRARY
        chapters.any { it.status == ExplorerStatus.UNMATCHED } -> ExplorerStatus.UNMATCHED
        chapters.any { it.status == ExplorerStatus.NOT_ON_SOURCE } -> ExplorerStatus.NOT_ON_SOURCE
        else -> ExplorerStatus.NONE
    }

    /** How the app knows a folder's source, given the [installed] and [stub] ids that have its name. */
    fun sourceState(installed: Boolean, stub: Boolean): SourceState = when {
        installed -> SourceState.INSTALLED
        stub -> SourceState.STUB
        else -> SourceState.UNKNOWN
    }

    /** [series] in [sort] order (biggest first, or by title), then by title and folder. */
    fun sorted(series: List<ExplorerSeries>, sort: ExplorerSort): List<ExplorerSeries> {
        val byTitle = Comparator<ExplorerSeries> { a, b -> a.title.compareToCaseInsensitiveNaturalOrder(b.title) }
            .thenBy { it.ref.source.lowercase() }
            .thenBy { it.ref.series }
        return when (sort) {
            ExplorerSort.SIZE -> series.sortedWith(compareByDescending<ExplorerSeries> { it.bytes }.then(byTitle))
            ExplorerSort.NAME -> series.sortedWith(byTitle)
        }
    }

    /** The status chips [series] shows: every status present but [ExplorerStatus.NONE]. */
    fun chips(series: List<ExplorerSeries>): Set<ExplorerStatus> =
        series.mapTo(HashSet()) { it.status } - ExplorerStatus.NONE

    /** Of the picked [statuses], those whose chip [series] still shows: a filter whose chip is gone is cleared. */
    fun activeStatuses(statuses: Set<ExplorerStatus>, series: List<ExplorerSeries>): Set<ExplorerStatus> =
        statuses intersect chips(series)

    /** [series] with one of [statuses] (all when empty). */
    fun filtered(series: List<ExplorerSeries>, statuses: Set<ExplorerStatus>) =
        series.filter { statuses.isEmpty() || it.status in statuses }

    /** Chapters biggest first or by title. */
    fun sortedChapters(chapters: List<ExplorerChapter>, sort: ExplorerSort): List<ExplorerChapter> {
        val byTitle = Comparator<ExplorerChapter> { a, b -> a.title.compareToCaseInsensitiveNaturalOrder(b.title) }
        return when (sort) {
            ExplorerSort.SIZE -> chapters.sortedWith(compareByDescending<ExplorerChapter> { it.bytes }.then(byTitle))
            ExplorerSort.NAME -> chapters.sortedWith(byTitle)
        }
    }

    /** The numbered chapter before the one [at] in [chapters], newest first, of another number than its own. */
    fun before(chapters: List<Chapter>, at: Int): Chapter? = chapters.subList(at + 1, chapters.size)
        .firstOrNull { it.isRecognizedNumber && it.chapterNumber != chapters[at].chapterNumber }

    /** What Select all picks of a series' [chapters]: an unclear one may be another's, so only by itself. */
    fun allOf(chapters: List<ExplorerChapter>): List<ExplorerChapter> = chapters.filter { it.unclear == null }

    /** The unclear files of [series] to ask about, by series and name. */
    fun unclear(series: List<ExplorerSeries>): List<Pair<ExplorerSeries, ExplorerChapter>> =
        sorted(series, ExplorerSort.NAME).flatMap { one ->
            sortedChapters(
                one.chapters.filter {
                    it.unclear != null && it.unclear.known != Known.LEFT
                },
                ExplorerSort.NAME,
            ).map {
                one to
                    it
            }
        }
}
