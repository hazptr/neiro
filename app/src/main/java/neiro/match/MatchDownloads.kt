package neiro.match

import android.app.Application
import android.content.Context
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.archive.archiveReader
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.downloads.FolderRef
import neiro.downloads.KeptFiles
import neiro.downloads.KeptRow
import neiro.downloads.MatchedFile
import neiro.downloads.MatchedRow
import neiro.downloads.MatchedRows
import neiro.downloads.MoveFile
import neiro.downloads.NotOnSource
import neiro.downloads.Place
import neiro.downloads.SeriesRef
import neiro.downloads.fileName
import neiro.downloads.isCbz
import neiro.migration.DownloadFiles
import neiro.migration.MigrationMessage
import neiro.migration.MigrationMessages
import neiro.migration.MoveKind
import neiro.migration.MoveProgress
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import java.io.InputStream
import java.text.NumberFormat
import kotlin.math.min
import kotlin.time.TimeSource
import ca.mpreg.imagedecoder.ImageDecoder as NativeImageDecoder

/**
 * What the Match sheet of series [mangaId] shows: its [title] ("Match downloads from X", the series' title when its rows
 * came from several sources), its [sheet], and [preview], a row's first page.
 */
class MatchSheetData(
    val mangaId: Long,
    val title: String,
    val sheet: SeriesSheet,
    val preview: suspend (Chapter) -> FirstPage?,
)

/** What Match to chapter… offers for series [mangaId]'s unmatched [row]: the chapters it may go onto, likeliest first. */
class RowChoices(val mangaId: Long, val row: Chapter, val chapters: List<Chapter>)

/**
 * Whether [chapter] is an unmatched download: a row a migration brought ([KeptRow.origin], in the series' kept rows
 * [kept]) that has its download ([downloaded]). The one test the chip, the sheet, Match to chapter… and the explorer's
 * Unmatched status share.
 */
fun isUnmatched(chapter: Chapter, kept: Map<String, KeptRow>, downloaded: Boolean): Boolean =
    downloaded && kept[chapter.url]?.origin != null

/** A row's first page, small; null [thumb] when it couldn't be read. */
class FirstPage(val thumb: ImageBitmap?)

/** What the Match host shows: a series' sheet, or Match to chapter… for one row. */
sealed interface MatchRequest {
    val mangaId: Long

    /** The sheet of series [mangaId]'s unmatched rows, those from [origin] only when set. */
    data class Sheet(override val mangaId: Long, val origin: String? = null) : MatchRequest

    /** Match to chapter… for row [rowId] of series [mangaId]. */
    data class Row(override val mangaId: Long, val rowId: Long) : MatchRequest
}

/** The Match sheet or picker open now, shown by [MatchSheetHost]. */
@Inject
@SingleIn(AppScope::class)
class MatchRequests {
    private val _open = MutableStateFlow<MatchRequest?>(null)
    val open: StateFlow<MatchRequest?> = _open.asStateFlow()

    fun open(request: MatchRequest) {
        _open.value = request
    }

    fun close(request: MatchRequest) {
        _open.compareAndSet(request, null)
    }
}

@ContributesTo(AppScope::class)
interface NeiroMatchGraph {
    val matchDownloads: MatchDownloads
    val matchRequests: MatchRequests
    val matchDismissals: MatchDismissals
}

internal fun matchGraph() = Injekt.get<Application>().metroGraph<NeiroMatchGraph>()

/**
 * What a match sends to the move journal: for each row and chapter (by id) the user matches, the row's download going
 * onto the chapter's name ([MoveFile.match]), checked against the series as it is now. A row gone meanwhile (matched,
 * deleted) is left out; one that can't go (its chapter not listed any more or downloaded, its file missing, the
 * chapter taken by an earlier pair) counts as not matched. Pure.
 */
internal object MatchPlan {

    class Planned(val files: List<MoveFile>, val notMatched: Int)

    /**
     * [pairs] against the series' [chapters] and its shown kept rows [kept] (by URL), [fileOf] giving each chapter's
     * download as [neiro.downloads.KeptFiles] does, [fileName] the name a chapter's download takes.
     */
    fun of(
        pairs: List<Pair<Long, Long>>,
        chapters: List<Chapter>,
        kept: Map<String, KeptRow>,
        fileOf: (Chapter) -> String?,
        fileName: (Chapter, cbz: Boolean) -> String,
    ): Planned {
        val byId = chapters.associateBy { it.id }
        val claimed = HashSet<Long>()
        var notMatched = 0
        val files = pairs.mapNotNull { (rowId, targetId) ->
            val row = byId[rowId]?.takeIf { kept[it.url]?.origin != null } ?: return@mapNotNull null
            val target = byId[targetId]?.takeIf { it.url !in kept }
            val file = fileOf(row)
            if (target == null || file == null || fileOf(target) != null || !claimed.add(target.id)) {
                notMatched++
                return@mapNotNull null
            }
            MoveFile(file, fileName(target, file.isCbz), row = null, match = MatchedRow(row.url, target.url))
        }
        return Planned(files, notMatched)
    }
}

/**
 * The Match tool: a series' unmatched downloads ([isUnmatched]: rows a migration brought, with a download), matched to
 * the chapters it lists ([sheet], [rowChoices]), and the match of the ones the user sends ([match]): each download is
 * renamed onto its chapter through the move journal ([DownloadFiles.moves], one folder), under the series' folder
 * lock, and each row merges right after its own rename ([neiro.downloads.MatchedRows]). The pill shows the progress and
 * the result.
 */
@Inject
@SingleIn(AppScope::class)
class MatchDownloads(
    private val context: Context,
    private val provider: DownloadProvider,
    private val downloadManager: DownloadManager,
    private val files: DownloadFiles,
    private val chapterRepository: ChapterRepository,
    private val getManga: GetManga,
    private val sourceManager: SourceManager,
    private val uploadsPreferences: ChapterUploadsPreferences,
    private val messages: MigrationMessages,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    /** What one series' rows read as: the rows the series page lists, the kept records, which files each has. */
    private class Series(
        val manga: Manga,
        val source: eu.kanade.tachiyomi.source.Source,
        val entries: Map<String, UniFile>,
        val shown: List<Chapter>,
        val kept: Map<String, KeptRow>,
        val keptFiles: KeptFiles,
    ) {
        fun unmatched(chapter: Chapter) = isUnmatched(chapter, kept, keptFiles.fileOf(chapter) != null)

        /** The listed chapters a row may go onto, in list order, and which of them are downloaded. */
        val targets: List<Chapter> get() = shown.filter { it.url !in kept }
        val downloaded: Set<Long> get() = targets.filterTo(HashSet()) { keptFiles.fileOf(it) != null }
            .mapTo(HashSet()) { it.id }
    }

    private suspend fun series(mangaId: Long): Series? {
        val manga = getManga.await(mangaId) ?: return null
        val source = sourceManager.getOrStub(manga.source)
        val dir = provider.findMangaDir(manga.title, source) ?: return null
        val entries = listed(dir) ?: return null
        val all = chapterRepository.getChapterByMangaId(manga.id)
        val shown = chapterRepository.getChapterByMangaId(manga.id, applyScanlatorFilter = true)
            .sortedBy { it.sourceOrder }
        return Series(
            manga,
            source,
            entries,
            shown,
            NotOnSource.keptNow(manga),
            NotOnSource.files(manga, all, entries.keys),
        )
    }

    private inline fun <T> reading(what: String, block: () -> T?): T? = try {
        block()
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        logcat(LogPriority.ERROR, e) { "Couldn't read $what" }
        null
    }

    /**
     * The sheet for [request]: the unmatched rows the series page lists (not by an excluded group), from its origin when
     * set, and the listed chapters they may go onto; null when there is no row to match.
     */
    suspend fun sheet(request: MatchRequest.Sheet): MatchSheetData? = withContext(Dispatchers.IO) {
        reading("the unmatched rows of ${request.mangaId}") {
            val series = series(request.mangaId) ?: return@reading null
            val rows = series.shown.filter { chapter ->
                series.unmatched(chapter) &&
                    (request.origin == null || series.kept[chapter.url]?.origin == request.origin)
            }
            if (rows.isEmpty()) return@reading null
            val origin = request.origin ?: rows.mapNotNull { series.kept[it.url]?.origin }.distinct().singleOrNull()
            val input = MatchInput(
                old = rows,
                targets = series.targets,
                targetDownloaded = series.downloaded,
                preferred = uploadsPreferences.effectiveOrder(series.manga),
                oldSourceName = origin.orEmpty(),
                targetLanguage = series.source.language,
            )
            MatchSheetData(
                mangaId = series.manga.id,
                title = origin?.let { context.stringResource(MR.strings.neiro_match_title, it) } ?: series.manga.title,
                sheet = withContext(Dispatchers.Default) { SeriesSheet(input) },
                preview = { chapter ->
                    withContext(Dispatchers.IO) {
                        series.keptFiles.fileOf(chapter)?.let(series.entries::get)?.let(::firstPage)
                    }
                },
            )
        }
    }

    /** Match to chapter… for [request]'s row: the listed chapters without a download, likeliest first. */
    suspend fun rowChoices(request: MatchRequest.Row): RowChoices? = withContext(Dispatchers.IO) {
        reading("the chapters for row ${request.rowId}") {
            val series = series(request.mangaId) ?: return@reading null
            val row = series.shown.firstOrNull { it.id == request.rowId }?.takeIf(series::unmatched)
                ?: return@reading null
            val input = MatchInput(
                old = listOf(row),
                targets = series.targets,
                targetDownloaded = series.downloaded,
                preferred = uploadsPreferences.effectiveOrder(series.manga),
                oldSourceName = series.kept[row.url]?.origin.orEmpty(),
                targetLanguage = series.source.language,
            )
            RowChoices(series.manga.id, row, withContext(Dispatchers.Default) { DownloadMatcher.ranked(input) })
        }
    }

    /** Matches [moves] of series [mangaId], in the app's scope: it finishes when the screen goes. */
    fun match(mangaId: Long, moves: List<DownloadMove>) {
        if (moves.isEmpty()) return
        val pairs = moves.map { it.old.id to it.target.id }
        scope.launch { run(mangaId, pairs) }
    }

    private suspend fun run(mangaId: Long, pairs: List<Pair<Long, Long>>) {
        val manga = getManga.await(mangaId) ?: return
        val source = sourceManager.getOrStub(manga.source)
        var matched = 0
        var failed = 0
        val mark = TimeSource.Monotonic.markNow()
        withContext(Dispatchers.IO) {
            files.awaitSweep()
            files.withFolders(listOf(files.ref(source, manga.title))) {
                withContext(NonCancellable) {
                    try {
                        val (done, notDone) = matchLocked(manga, source, pairs)
                        matched = done
                        failed = notDone
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Failed to match the rows of ${manga.title}" }
                        failed = maxOf(pairs.size - matched, 1)
                    } finally {
                        messages.progress(null)
                    }
                }
            }
        }
        logcat(LogPriority.INFO) { "Matched $matched of ${pairs.size} rows of ${manga.title} in ${mark.elapsedNow()}" }
        say(matched, failed)
    }

    /**
     * The match, holding the series' folder lock: how many rows matched, and how many didn't. A row counts as matched
     * only once it is gone onto its chapter; one whose file moved but which stayed (its chapter left the list
     * meanwhile) owns the file and counts as not matched.
     */
    private suspend fun matchLocked(
        manga: Manga,
        source: eu.kanade.tachiyomi.source.Source,
        pairs: List<Pair<Long, Long>>,
    ): Pair<Int, Int> {
        val dir = provider.findMangaDir(manga.title, source) ?: throw IOException("No download folder")
        val place = Place(
            FolderRef(provider.getSourceDirName(source), dir.name ?: throw IOException("Unnamed folder")),
            dir.uri.toString(),
        )
        // Whatever an interrupted earlier move left is put right first
        files.recover(place)
        val entries = listed(dir) ?: throw IOException("Couldn't list ${place.ref}")
        val chapters = chapterRepository.getChapterByMangaId(manga.id)
        val keptFiles = NotOnSource.files(manga, chapters, entries.keys)
        val planned = MatchPlan.of(
            pairs = pairs,
            chapters = chapters,
            kept = NotOnSource.keptNow(manga),
            fileOf = keptFiles::fileOf,
            fileName = { chapter, cbz -> provider.fileName(chapter, cbz) },
        )
        if (planned.files.isEmpty()) return 0 to planned.notMatched
        // A download of a chapter that gets a file now would land on it, or fail on it
        val targets = chapters.filter { chapter -> planned.files.any { it.match?.chapter == chapter.url } }
            .mapTo(HashSet()) { it.id }
        downloadManager.getQueuedDownloadsByChapterId()
            .filterKeys { it in targets }
            .values.toList()
            .takeIf { it.isNotEmpty() }
            ?.let { downloadManager.cancelQueuedDownloads(it) }
        val series = SeriesRef(manga.source, manga.url)
        // A file under its chapter's name already (a row kept when its chapter left, listed again) only merges
        val (here, moving) = planned.files.partition { it.original.equals(it.final, ignoreCase = true) }
        if (here.isNotEmpty()) {
            MatchedRows.match(series, place.uri, here.map { MatchedFile(it.match!!, it.original) }, restored = false)
        }
        if (moving.isNotEmpty()) {
            messages.progress(MoveProgress(0, moving.size, MoveKind.MATCH))
            files.moves.move(
                origin = place,
                target = place,
                files = moving,
                keep = false,
                reserved = emptyList(),
                series = series,
                onEach = { done, total -> messages.progress(MoveProgress(done, total, MoveKind.MATCH)) },
                resync = { files.refresh(dir to manga) },
            )
        }
        val rowsLeft = chapterRepository.getChapterByMangaId(manga.id).mapTo(HashSet()) { it.url }
        val matched = planned.files.count { it.match!!.row !in rowsLeft }
        return matched to planned.notMatched + planned.files.size - matched
    }

    /** "10 matched · 1 not matched" on the pill. */
    private fun say(matched: Int, failed: Int) {
        val numbers = NumberFormat.getIntegerInstance()
        val text = listOfNotNull(
            matched.takeIf { it > 0 }
                ?.let { context.pluralStringResource(MR.plurals.neiro_match_matched, it, numbers.format(it)) },
            failed.takeIf { it > 0 }
                ?.let { context.pluralStringResource(MR.plurals.neiro_match_not_matched, it, numbers.format(it)) },
        ).joinToString(" · ")
        if (text.isNotEmpty()) messages.messages.trySend(MigrationMessage(text))
    }

    /** [dir]'s entries by name, without our own files in flight and the downloader's temporary folders. */
    private fun listed(dir: UniFile): Map<String, UniFile>? = dir.listFiles()?.mapNotNull { file ->
        val name = file.name ?: return@mapNotNull null
        if (name.startsWith('.') || name.endsWith(Downloader.TMP_DIR_SUFFIX)) null else name to file
    }?.toMap()

    /** [file]'s first page, as the reader orders them; null when it can't be read. */
    private fun firstPage(file: UniFile): FirstPage? = try {
        if (file.isDirectory) {
            val images = file.listFiles().orEmpty()
                .filter { it.isFile && ImageUtil.isImage(it.name) }
                .sortedWith { a, b -> a.name.orEmpty().compareToCaseInsensitiveNaturalOrder(b.name.orEmpty()) }
            FirstPage(images.firstOrNull()?.openInputStream()?.use(::decodeThumb))
        } else if (file.extension.equals("cbz", ignoreCase = true)) {
            file.archiveReader(context).use { reader ->
                val names = reader.useEntries { entries ->
                    entries.filter { it.isFile && ImageUtil.isImage(it.name) }.map { it.name }.toList()
                }.sortedWith { a, b -> a.compareToCaseInsensitiveNaturalOrder(b) }
                FirstPage(names.firstOrNull()?.let { reader.getInputStream(it)?.use(::decodeThumb) })
            }
        } else {
            null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Couldn't read the first page of ${file.name}" }
        null
    }

    /** The top of a page as tall as a 3:4 cover (a long strip's first screen), at least [THUMB_WIDTH] wide. */
    private fun decodeThumb(stream: InputStream): ImageBitmap? = NativeImageDecoder.open(stream).use { decoder ->
        val width = decoder.width
        val height = decoder.height
        if (width <= 0 || height <= 0) return null
        var sample = 1
        while (width / (sample * 2) >= THUMB_WIDTH) sample *= 2
        decoder.decodeToBitmap(Rect(0, 0, width, min(height, width * 4 / 3)), sample).asImageBitmap()
    }

    private companion object {
        const val THUMB_WIDTH = 192
    }
}
