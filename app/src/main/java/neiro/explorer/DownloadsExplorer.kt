package neiro.explorer

import android.app.Application
import android.content.Context
import android.text.format.Formatter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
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
import neiro.data.db.NeiroDb
import neiro.details.sourceTitle
import neiro.downloads.ChapterAddress
import neiro.downloads.DownloadIndex
import neiro.downloads.DownloadSizes
import neiro.downloads.FileEntry
import neiro.downloads.FolderFiles
import neiro.downloads.FolderRef
import neiro.downloads.KeptRow
import neiro.downloads.Known
import neiro.downloads.MoveToLocal
import neiro.downloads.NotOnSource
import neiro.downloads.PickedFiles
import neiro.downloads.SeriesFiles
import neiro.downloads.StoredFolders
import neiro.downloads.address
import neiro.downloads.cacheName
import neiro.downloads.collisionKey
import neiro.downloads.diskName
import neiro.downloads.withoutCbz
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.look.counted
import neiro.look.dotted
import neiro.migration.DownloadCounts
import neiro.migration.DownloadFiles
import neiro.migration.FolderChapters
import neiro.migration.MovePicked
import neiro.migration.downloadsMessage
import neiro.pill.PillMessage
import neiro.pill.PillMessages
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.GetManga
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

/** What the [DownloadIndex] knows the folder by. */
private val FolderRef.key: String get() = DownloadIndex.folderKey(source, series)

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
 * The downloads explorer's data and verbs: every series folder with downloads, read from the download index (and, for
 * sources the app doesn't know and for sizes, from [DownloadSizes]), and Move to…, To Local and Delete, each through the
 * folder locks and the move journal as the rest of the app's download file work.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadsExplorer internal constructor(
    private val context: Context,
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val sourceManager: SourceManager,
    private val getManga: GetManga,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
    private val db: NeiroDb,
    private val files: DownloadFiles,
    private val folders: StoredFolders,
    private val seriesFiles: SeriesFiles,
    private val sizes: DownloadSizes,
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
    suspend fun load(hidden: Set<Long>): List<ExplorerSeries> = withContext(Dispatchers.IO) {
        downloadCache.awaitIndex()
        val cache = downloadCache.folders()
        val installed = sourceManager.getOnlineSources().associateBy { it.id }
        val stubs = sourceManager.getStubSources().associateBy { it.id }
        val sizes = this@DownloadsExplorer.sizes.read()
        val sources = HashMap<Long, Source>()
        suspend fun sourceOf(id: Long): Source =
            sources.getOrPut(id) { installed[id] ?: stubs[id] ?: sourceManager.getOrStub(id) }
        val knownDirs = (installed.values + stubs.values).mapTo(HashSet()) {
            provider.getSourceDirName(it).lowercase()
        }

        class Folder(val ref: FolderRef) {
            val ids = LinkedHashSet<Long>()
            val names = LinkedHashSet<String>()
        }
        val folders = LinkedHashMap<FolderRef, Folder>()
        fun folder(ref: FolderRef) =
            folders.getOrPut(FolderRef(ref.source.lowercase(), ref.series.lowercase())) { Folder(ref) }
        cache.forEach { (id, series) ->
            val sourceDir = provider.getSourceDirName(sourceOf(id))
            series.forEach { (name, chapters) ->
                if (chapters.isEmpty()) return@forEach
                folder(FolderRef(sourceDir, name)).apply {
                    ids += id
                    names += chapters
                }
            }
        }
        sizes?.folders.orEmpty().filter { it.source.lowercase() !in knownDirs }.forEach { indexed ->
            folder(indexed.ref).names += indexed.entries.keys.map { it.cacheName }
        }

        val records = NotOnSource.store.all()
        val owners = ownersOf(folders.values.flatMapTo(HashSet()) { it.ids })
        val hiddenKeys = keysOf(hidden)
        val byFolder = owners.groupBy { it.key.source to it.folder }
        folders.values.flatMap { folder ->
            val ref = folder.ref
            val sized = sizes?.of(ref)
            val state = ExplorerModel.sourceState(
                installed = folder.ids.any { it in installed },
                stub = folder.ids.any { it in stubs },
            )
            val names = folder.names.map { sized.diskName(it) }
            val theirs = folder.ids.flatMap { byFolder[it to ref.series.lowercase()].orEmpty() }
                .sortedWith(compareBy({ !it.isFavorite }, { it.id }))
            val mangas = theirs.mapNotNull { getManga.await(it.id) }
            val entries = mangas.firstOrNull()?.let { NotOnSource.graph().chapterFiles.look(it, names.toSet()) }
                ?: provider.neiroIndex.folder(ref.key)
            val source = folder.ids.firstOrNull()?.let { sourceOf(it) }
            rowsOf(names, mangas, entries, hiddenKeys).map { (manga, names) ->
                val chapterOf = HashMap<String, Chapter>()
                var kept = emptyMap<String, KeptRow>()
                if (manga != null) {
                    val chapters = chapterRepository.getChapterByMangaId(manga.id).sortedBy { it.sourceOrder }
                    kept = records[SeriesKey.of(manga)].orEmpty().filterValues { it.hidden == null }
                    NotOnSource.graph().chapterFiles.chapterOf(manga, chapters, names).forEach { (file, chapter) ->
                        chapterOf[collisionKey(file)] = chapter
                    }
                }
                val chapters = names.map { name ->
                    val chapter = chapterOf[collisionKey(name)]
                    ExplorerChapter(
                        file = name,
                        chapter = chapter,
                        leaves = chapter != null && chapter.url in kept,
                        status = if (manga?.favorite == true) {
                            ExplorerModel.chapterStatus(chapter, kept)
                        } else {
                            ExplorerStatus.NONE
                        },
                        bytes = sized?.entries?.get(name) ?: -1,
                        unclear = entries[name]?.takeIf { it.isUnclear && manga != null },
                    )
                }
                ExplorerSeries(
                    ref = ref,
                    title = manga?.title ?: ref.series,
                    sourceName = source?.name ?: FolderChapters.label(ref.source).first,
                    source = state,
                    manga = manga,
                    status = ExplorerModel.status(state, manga, chapters),
                    chapters = chapters,
                )
            }
        }
    }

    /**
     * Whose row each of [names] in a folder is in, by its [entries]; [mangas]: the series whose title gives it, those of the
     * library first. An unclear one is in that of the first it may be. One nobody has is the only series', else in the row
     * of null, and so are those of a series the folder isn't named for. None that is one of [hidden]'s, nor in a folder
     * with one any that isn't known to be another's.
     */
    private suspend fun rowsOf(
        names: List<String>,
        mangas: List<Manga>,
        entries: FolderFiles,
        hidden: Set<SeriesKey>,
    ): Map<Manga?, List<String>> {
        val byKey = mangas.associateBy(SeriesKey::of)
        val hasHidden = byKey.keys.any { it in hidden }
        val rows = LinkedHashMap<Manga?, MutableList<String>>()
        names.forEach { name ->
            val entry = entries[name]
            val of = entry?.chapter?.of
            if (of in hidden || (hasHidden && of !in byKey)) return@forEach
            val key = when {
                of != null -> of

                entry?.isUnclear == true && mangas.size > 1 -> {
                    val near = near(mangas.first(), name).mapTo(HashSet()) { it.of }
                    byKey.keys.find { it in near } ?: byKey.keys.first()
                }

                else -> byKey.keys.singleOrNull()
            }
            rows.getOrPut(byKey[key], ::ArrayList) += name
        }
        return rows
    }

    /** A series of the database, and the [folder] its title names. */
    private class Owner(val id: Long, val key: SeriesKey, val folder: String, val isFavorite: Boolean)

    /** Of the series [ids], wherever they are: one that went to another source may have left files behind. */
    private suspend fun keysOf(ids: Set<Long>): Set<SeriesKey> = ids.chunked(500).flatMapTo(HashSet()) { some ->
        db.query(
            "SELECT source_id, remote_url FROM manga WHERE id IN (${some.joinToString { "?" }})",
            *some.toTypedArray(),
        ) { SeriesKey(getLong(0)!!, getString(1)!!) }
    }

    /** The database series of [sourceIds]. */
    private suspend fun ownersOf(sourceIds: Set<Long>): List<Owner> {
        if (sourceIds.isEmpty()) return emptyList()
        return db.query(
            "SELECT id, source_id, remote_url, remote_title, user_favorite_at IS NOT NULL FROM manga " +
                "WHERE source_id IN (${sourceIds.joinToString { "?" }})",
            *sourceIds.toTypedArray(),
        ) {
            Owner(
                id = getLong(0)!!,
                key = SeriesKey(getLong(1)!!, getString(2)!!),
                folder = provider.getMangaDirName(getString(3)!!).lowercase(),
                isFavorite = getLong(4) == 1L,
            )
        }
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
    fun reindex() = NotOnSource.graph().chapterFiles.reindex()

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

    private suspend fun near(manga: Manga, file: String) = NotOnSource.graph().chapterFiles.near(manga, file.withoutCbz)

    /** Whether [file] of [series] is there, and may still be any of several chapters. */
    suspend fun isUnclear(series: ExplorerSeries, file: ExplorerChapter): Boolean {
        val manga = series.manga ?: return false
        downloadCache.awaitIndex()
        return provider.neiroIndex.folder(series.ref.key)[file.file]?.isUnclear == true &&
            downloadCache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty()
                .any { collisionKey(it) == collisionKey(file.file) }
    }

    /**
     * The chapters the unclear [file] of [series] may be, as their lists have them; none of the series [hidden]. Once its
     * name fits none any more, all without a file of the series that share the folder, and where each has one, all.
     */
    suspend fun choices(series: ExplorerSeries, file: ExplorerChapter, hidden: Set<Long>): List<UnclearChoice> =
        withContext(Dispatchers.IO) {
            val manga = series.manga?.takeIf { it.id !in hidden } ?: return@withContext emptyList()
            val chapterFiles = NotOnSource.graph().chapterFiles
            // Of all that share the folder, not those of its row alone
            val names = downloadCache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty()
            val near = near(manga, file.file).groupBy({ it.of }, { it.chapter })
            val all = near.keys.ifEmpty { chapterFiles.sharing(manga) }.flatMap { key ->
                val owner = mangaRepository.getMangaByUrlAndSourceId(key.url, key.source)?.takeIf { it.id !in hidden }
                    ?: return@flatMap emptyList()
                val filesOf = chapterFiles.filesOf(owner, names)
                val chapters = chapterRepository.getChapterByMangaId(owner.id).sortedBy { it.sourceOrder }
                val urls = near[key]
                chapters.withIndex().filter { urls == null || it.value.url in urls }.map { (at, chapter) ->
                    UnclearChoice(owner, chapter, filesOf(chapter).isNotEmpty(), ExplorerModel.before(chapters, at))
                }
            }
            if (near.isEmpty()) all.filterNot { it.isDownloaded }.ifEmpty { all } else all
        }

    /**
     * The unclear [file] of [series] is [choice]'s, one of its [choices] without a file. As with the next two, whether that
     * worked: not once the file is a chapter's or gone, nor once the chapter has a file, or isn't there as it was shown.
     */
    @IgnorableReturnValue
    suspend fun give(series: ExplorerSeries, file: ExplorerChapter, choice: UnclearChoice): Boolean {
        val address = choice.manga.address(choice.chapter)
        return answer(series, FileEntry(file.file, address)) { names ->
            isStillUnclear(series, file) && isAt(address, choice.chapter.id) &&
                NotOnSource.graph().chapterFiles.filesOf(choice.manga, names)(choice.chapter).isEmpty()
        }
    }

    /** The unclear [file] of [series] stays so, and isn't asked about any more. */
    @IgnorableReturnValue
    suspend fun leave(series: ExplorerSeries, file: ExplorerChapter): Boolean =
        answer(series, unclear(file).copy(known = Known.LEFT)) { isStillUnclear(series, file) }

    /** Takes back what was said of [file] of [series]: it is as unclear as it was. */
    @IgnorableReturnValue
    suspend fun askAgain(series: ExplorerSeries, file: ExplorerChapter): Boolean =
        answer(series, unclear(file)) { true }

    private fun unclear(file: ExplorerChapter) = file.unclear ?: FileEntry(file.file, null, Known.NAME)

    private fun isStillUnclear(series: ExplorerSeries, file: ExplorerChapter): Boolean =
        provider.neiroIndex.folder(series.ref.key)[file.file]?.isUnclear == true

    /** Whether the chapter of [id] still has [address]. */
    private suspend fun isAt(address: ChapterAddress, id: Long): Boolean = db.queryOne(
        "SELECT 1 FROM chapter JOIN manga ON manga.id = chapter.manga_id " +
            "WHERE chapter.id = ? AND chapter.remote_url = ? AND manga.source_id = ? AND manga.remote_url = ?",
        id,
        address.chapter,
        address.source,
        address.series,
    ) { } != null

    /** Puts [entry] for a file that is in the folder of [series] when it [isRight], given the names of all files there. */
    private suspend fun answer(
        series: ExplorerSeries,
        entry: FileEntry,
        isRight: suspend (Set<String>) -> Boolean,
    ): Boolean {
        val ref = series.ref
        var isStored = false
        val isDone = verb {
            files.withFolders(listOf(ref)) {
                val names = folders.place(ref)?.let(folders::chapterEntries).orEmpty().toSet()
                isStored = names.any { collisionKey(it) == collisionKey(entry.name) } && db.transaction {
                    // Nothing can change between the look and the answer
                    isRight(names).also { if (it) provider.neiroIndex.change(ref.key, listOf(entry)) }
                }
                // Has the lists look again
                folders.resyncFolder(ref)
            }
        }
        return isDone && isStored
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
            files.awaitSweep()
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
