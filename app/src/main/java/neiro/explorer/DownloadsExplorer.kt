package neiro.explorer

import android.app.Application
import android.content.Context
import android.text.format.Formatter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.downloads.DownloadRow
import neiro.downloads.DownloadRows
import neiro.downloads.DownloadSizes
import neiro.downloads.FileEntry
import neiro.downloads.Known
import neiro.downloads.MoveToLocal
import neiro.downloads.PickedFiles
import neiro.downloads.SeriesFiles
import neiro.downloads.UnclearChoice
import neiro.downloads.UnclearDownloads
import neiro.library.HiddenSeries
import neiro.look.counted
import neiro.look.dotted
import neiro.migration.DownloadCounts
import neiro.migration.FolderChapters
import neiro.migration.MovePicked
import neiro.migration.downloadsMessage
import neiro.pill.PillMessage
import neiro.pill.PillMessages
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

@ContributesTo(AppScope::class)
interface NeiroExplorerGraph {
    val downloadsExplorer: DownloadsExplorer
}

/** How often a delete's progress is shown at most. */
private val PROGRESS_EVERY = 250.milliseconds

internal fun explorerGraph() = Injekt.get<Application>().metroGraph<NeiroExplorerGraph>()

/** What a verb works on: [series]' folder, only [chapters] of it when set (null: all of it). */
data class ExplorerSelection(val series: ExplorerSeries, val chapters: List<ExplorerChapter>? = null) {
    val whole: Boolean get() = chapters == null

    val items: List<ExplorerChapter> get() = chapters ?: series.chapters

    val bytes: Long get() = items.sumOf { it.bytes.coerceAtLeast(0) }

    /** Every chapter's size is known. */
    val sizeKnown: Boolean get() = items.all { it.bytes >= 0 }

    val picked: PickedFiles
        get() = PickedFiles(series.ref, series.manga, items.associate { it.file to it.chapter }, isAll = whole)

    /** The chapters a delete takes out of the series' list with their files ([ExplorerChapter.leaves]). */
    val leaving: Int get() = items.count { it.leaves }
}

/**
 * The downloads explorer's data and verbs: every series with downloads ([DownloadRows]), and Move to…, To Local, Delete and
 * the answers to what an unclear file is, one at a time. Which files are whose, and where they are, it isn't told: it says
 * what the user picked, and hears how many went.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadsExplorer internal constructor(
    private val context: Context,
    private val sourceManager: SourceManager,
    private val mangaRepository: MangaRepository,
    private val rows: DownloadRows,
    private val sizes: DownloadSizes,
    private val unclear: UnclearDownloads,
    private val seriesFiles: SeriesFiles,
    private val movePicked: MovePicked,
    private val moveToLocal: MoveToLocal,
    private val messages: PillMessages,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    /** Runs a verb in the app's scope, so leaving the screen doesn't stop it. */
    fun start(verb: suspend DownloadsExplorer.() -> Unit) {
        scope.launch { verb() }
    }

    /** One verb at a time; a scan waits for it. */
    private val working = Mutex()

    private val _changes = MutableStateFlow(0)

    /** Moves on after each change the list should show (a verb done, a scan). */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private fun changed() {
        _changes.value++
    }

    /** Whether the downloads folder was ever read for sizes. */
    fun indexed(): Boolean = sizes.read() != null

    /**
     * Every series folder with downloads, once for each series that has some in it, but those of the series in [hidden]
     * (locked views hide them). What nobody has in a folder several series may have is in a row without one.
     */
    suspend fun load(hidden: Set<Long>): List<ExplorerSeries> =
        withContext(Dispatchers.IO) { rows.all(hidden).map(::seriesOf) }

    private fun seriesOf(row: DownloadRow): ExplorerSeries {
        val folder = row.folder
        val manga = row.manga
        val kept = row.kept
        val state = ExplorerModel.sourceState(installed = row.isInstalled, stub = row.isStub)
        val chapters = row.files.map { file ->
            val chapter = file.chapter
            ExplorerChapter(
                file = file.name,
                chapter = chapter,
                leaves = chapter != null && chapter.url in kept,
                status = if (manga?.favorite ==
                    true
                ) {
                    ExplorerModel.chapterStatus(chapter, kept)
                } else {
                    ExplorerStatus.NONE
                },
                bytes = file.bytes,
                unclear = file.unclear,
            )
        }
        return ExplorerSeries(
            ref = folder,
            title = manga?.title ?: folder.series,
            sourceName = row.source?.name ?: FolderChapters.label(folder.source).first,
            source = state,
            manga = manga,
            status = ExplorerModel.status(state, manga, chapters),
            chapters = chapters,
        )
    }

    /**
     * Sizes the list lacks: with no size index yet, the whole downloads folder is read once; else the folders whose
     * chapters it doesn't have (downloaded since the last index rebuild) are listed again. True when anything changed.
     */
    suspend fun measureMissing(series: List<ExplorerSeries>): Boolean = withContext(Dispatchers.IO) {
        if (!indexed()) return@withContext scan()
        val missing = series.filter { !it.sizeKnown }
        if (missing.isEmpty()) return@withContext false
        sizes.refresh(missing.map { it.ref }.distinct())
        true
    }

    /** The download index was rebuilt: the sizes are read again, if they ever were ([measureMissing] reads the first). */
    fun indexRebuilt() = start { if (!indexed() || !scan()) changed() }

    /** Reads the whole downloads folder for the size index; false when it can't be read, and nothing changed. */
    suspend fun scan(): Boolean = withContext(Dispatchers.IO) {
        working.withLock {
            if (!sizes.scan()) return@withContext false
        }
        changed()
        true
    }

    /** The download index rebuilt from disk (Mihon's "Reindex downloads"), and the size index after it. */
    fun reindex() = rows.reindex()

    /** The library's series, each with its source's name, for Move to…'s picker; Local's take no downloads. */
    suspend fun library(): List<Pair<Manga, String>> = withContext(Dispatchers.IO) {
        HiddenSeries.awaitVisible(mangaRepository.getFavorites()) { it.id }
            .filterNot { it.isLocal() }
            .map { it to sourceManager.getOrStub(it.source).name }
    }

    /** Move to…: each selection's downloads onto [target] ([MovePicked]). */
    @IgnorableReturnValue
    suspend fun moveTo(selections: List<ExplorerSelection>, target: Manga) = verb {
        val counts = DownloadCounts(copy = false)
        selections.forEach { counts += movePicked.move(it.picked, target) }
        say(downloadsMessage(context, counts))
    }

    /** To Local: each selection's downloads into Local source's folder ([MoveToLocal]). */
    @IgnorableReturnValue
    suspend fun toLocal(selections: List<ExplorerSelection>) = verb {
        val counts = DownloadCounts(copy = false)
        selections.forEach { counts += moveToLocal.move(it.picked) }
        say(
            listOfNotNull(
                context.counted(MR.plurals.neiro_explorer_to_local_done, counts.placed),
                context.counted(MR.plurals.neiro_migration_downloads_not_moved, counts.failed),
            ).dotted().ifEmpty { null },
        )
    }

    private val _deleting = MutableStateFlow(emptySet<ExplorerEntry>())

    /** The entries a delete asked for hasn't finished with yet: their rows are busy. */
    val deleting: StateFlow<Set<ExplorerEntry>> = _deleting.asStateFlow()

    /**
     * Delete: each selection's files ([SeriesFiles.delete]). Its rows are [deleting] and its progress shows from the start;
     * it ends saying what it freed and what stayed, unless it [isQuiet]. Whether all of it is gone.
     */
    @IgnorableReturnValue
    suspend fun delete(selections: List<ExplorerSelection>, isQuiet: Boolean = false): Boolean {
        val tally = DeleteTally(selections)
        fun showProgress() {
            if (!isQuiet) messages.progress(tally.progress())
        }
        val entries = entriesOf(selections).keys
        _deleting.update { it + entries }
        if (messages.progress.value == null) showProgress()
        verb {
            val began = TimeSource.Monotonic.markNow()
            try {
                showProgress()
                // The pill redraws on each change, which slows a fast run of deletes: a few times a second is enough
                var shown = TimeSource.Monotonic.markNow()
                val mark = { entry: ExplorerEntry, gone: Boolean ->
                    tally.marked(entry, gone)
                    synchronized(tally) {
                        if (shown.elapsedNow() >= PROGRESS_EVERY) {
                            showProgress()
                            shown = TimeSource.Monotonic.markNow()
                        }
                    }
                }
                try {
                    selections.forEach { selection ->
                        val ref = selection.series.ref
                        seriesFiles.delete(selection.picked) { file, gone -> mark(ExplorerEntry.of(ref, file), gone) }
                        tally.settle(ref)
                        showProgress()
                    }
                } finally {
                    sizes.refresh(selections.map { it.series.ref })
                }
            } finally {
                logcat(LogPriority.INFO) { "Deleted ${tally.deleted} of ${tally.total} in ${began.elapsedNow()}" }
                if (!isQuiet) messages.progress(null)
                _deleting.update { it - entries }
                if (!isQuiet) say(deletedMessage(tally))
            }
        }
        return tally.failed == 0
    }

    /** Whether [file] of [series] is there, and may still be any of several chapters. */
    suspend fun isUnclear(series: ExplorerSeries, file: ExplorerChapter): Boolean =
        series.manga?.let { unclear.isUnclear(series.ref, it, file.file) } == true

    /** The chapters the unclear [file] of [series] may be; none of the series [hidden] ([UnclearDownloads.choices]). */
    suspend fun choices(series: ExplorerSeries, file: ExplorerChapter, hidden: Set<Long>): List<UnclearChoice> =
        series.manga?.let { unclear.choices(it, file.file, hidden) }.orEmpty()

    /** The unclear [file] of [series] is [choice]'s. As with the next two, whether that worked ([UnclearDownloads.give]). */
    @IgnorableReturnValue
    suspend fun give(series: ExplorerSeries, file: ExplorerChapter, choice: UnclearChoice): Boolean =
        answer { unclear.give(series.ref, file.file, choice) }

    /** The unclear [file] of [series] stays so, and isn't asked about any more. */
    @IgnorableReturnValue
    suspend fun leave(series: ExplorerSeries, file: ExplorerChapter): Boolean =
        answer { unclear.leave(series.ref, file.entry) }

    /** Takes back what was said of [file] of [series]: it is as unclear as it was. */
    @IgnorableReturnValue
    suspend fun askAgain(series: ExplorerSeries, file: ExplorerChapter): Boolean =
        answer { unclear.askAgain(series.ref, file.entry) }

    private val ExplorerChapter.entry get() = unclear ?: FileEntry(file, null, Known.NAME)

    private suspend fun answer(store: suspend () -> Boolean): Boolean {
        var isStored = false
        return verb { isStored = store() } && isStored
    }

    /** "Deleted 1.2 GB" (or how many, when a size is unknown), and how many stayed. */
    private fun deletedMessage(tally: DeleteTally): String? {
        val deleted = if (tally.deleted > 0 && tally.sizeKnown) {
            context.stringResource(
                MR.strings.neiro_explorer_deleted_size,
                Formatter.formatShortFileSize(context, tally.freed),
            )
        } else {
            context.counted(MR.plurals.neiro_explorer_deleted, tally.deleted)
        }
        return listOfNotNull(deleted, context.counted(MR.plurals.neiro_explorer_not_deleted, tally.failed))
            .dotted().ifEmpty { null }
    }

    /** Runs a verb after the sweep, one at a time, then says the list changed; whether it came to its end. */
    @IgnorableReturnValue
    private suspend fun verb(block: suspend () -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            rows.awaitSettled()
            working.withLock { block() }
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Downloads explorer verb failed" }
            false
        } finally {
            changed()
        }
    }

    private fun say(text: String?) {
        text?.let { messages.messages.trySend(PillMessage(it)) }
    }
}
