package neiro.explorer

import android.app.Application
import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.data.db.NeiroDb
import neiro.downloads.DownloadLocation
import neiro.downloads.FolderRef
import neiro.downloads.Listing
import neiro.downloads.NotOnSource
import neiro.downloads.Outcome
import neiro.downloads.Place
import neiro.downloads.collisionKey
import neiro.migration.DownloadCounts
import neiro.migration.DownloadFiles
import neiro.migration.MigrationMessage
import neiro.migration.MigrationMessages
import neiro.migration.MoveDownloadsToTarget
import neiro.migration.MoveKind
import neiro.migration.MoveProgress
import neiro.migration.downloadsMessage
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.text.NumberFormat

@ContributesTo(AppScope::class)
interface NeiroExplorerGraph {
    val downloadsExplorer: DownloadsExplorer
}

internal fun explorerGraph() = Injekt.get<Application>().metroGraph<NeiroExplorerGraph>()

/** What a verb works on: [series]' folder, only [chapters] of it when set (null: all of it). */
data class ExplorerSelection(val series: ExplorerSeries, val chapters: List<ExplorerChapter>? = null) {
    val whole: Boolean get() = chapters == null

    val items: List<ExplorerChapter> get() = chapters ?: series.chapters

    val bytes: Long get() = items.sumOf { it.bytes.coerceAtLeast(0) }

    /** Every chapter's size is known. */
    val sizeKnown: Boolean get() = items.all { it.bytes >= 0 }

    /** The chapters a delete takes out of the series' list with their files ([ExplorerChapter.leaves]). */
    val leaving: Int get() = items.count { it.leaves }
}

/**
 * The downloads explorer's data and verbs: every series folder with downloads, read from the download index (and, for
 * sources the app doesn't know and for sizes, from [SizeIndex]), and Move to…, To Local and Delete, each through the
 * folder locks and the move journal as the rest of the app's download file work.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadsExplorer(
    private val context: Context,
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val sourceManager: SourceManager,
    private val getManga: GetManga,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
    private val db: NeiroDb,
    private val files: DownloadFiles,
    private val migrate: MoveDownloadsToTarget,
    private val storageManager: StorageManager,
    private val messages: MigrationMessages,
    private val coverCache: CoverCache,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    /** Runs a verb in the app's scope, so leaving the screen doesn't stop it. */
    fun start(verb: suspend DownloadsExplorer.() -> Unit) {
        scope.launch { verb() }
    }

    private val index = SizeIndexFile(File(context.noBackupFilesDir, "neiro_download_sizes.json"))

    /** One verb at a time; a scan waits for it. */
    private val working = Mutex()

    private val _changes = MutableStateFlow(0)

    /** Moves on after each change the list should show (a verb done, a scan). */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private fun changed() {
        _changes.value++
    }

    /** Whether the downloads folder was ever read for sizes. */
    fun indexed(): Boolean = index.read() != null

    /** Every series folder with downloads. */
    suspend fun load(): List<ExplorerSeries> = withContext(Dispatchers.IO) {
        downloadCache.awaitIndex()
        val cache = downloadCache.folders()
        val installed = sourceManager.getOnlineSources().associateBy { it.id }
        val stubs = sourceManager.getStubSources().associateBy { it.id }
        val sizes = index.read()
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

        val candidates = seriesByFolder(folders.values.flatMapTo(HashSet()) { it.ids })
        folders.values.map { folder ->
            val ref = folder.ref
            val sized = sizes?.of(ref)
            val state = ExplorerModel.sourceState(
                installed = folder.ids.any { it in installed },
                stub = folder.ids.any { it in stubs },
            )
            val pick = folder.ids
                .flatMap { candidates[it to ref.series.lowercase()].orEmpty() }
                .minWithOrNull(compareBy({ !it.second }, { it.first }))
            val manga = pick?.let { getManga.await(it.first) }
            val names = folder.names.map { sized.diskName(it) }
            val chapterOf = HashMap<String, Chapter>()
            var kept = emptyMap<String, neiro.downloads.KeptRow>()
            if (manga != null) {
                val chapters = chapterRepository.getChapterByMangaId(manga.id).sortedBy { it.sourceOrder }
                kept = NotOnSource.keptNow(manga)
                migrate.downloads(manga, chapters, names).forEach { (chapter, file) ->
                    chapterOf[collisionKey(file)] = chapter
                }
            }
            val chapters = names.map { name ->
                val chapter = chapterOf[collisionKey(name)]
                ExplorerChapter(
                    file = name,
                    chapter = chapter,
                    leaves = chapter != null && chapter.url in kept,
                    status = if (manga?.favorite ==
                        true
                    ) {
                        ExplorerModel.chapterStatus(chapter, kept)
                    } else {
                        ExplorerStatus.NONE
                    },
                    bytes = sized?.entries?.get(name) ?: -1,
                )
            }
            val source = folder.ids.firstOrNull()?.let { sourceOf(it) }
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

    /** The database series of [sourceIds], by source id and the folder their title names: (id, in library). */
    private suspend fun seriesByFolder(sourceIds: Set<Long>): Map<Pair<Long, String>, List<Pair<Long, Boolean>>> {
        if (sourceIds.isEmpty()) return emptyMap()
        val rows = db.query(
            "SELECT id, source_id, remote_title, user_favorite_at IS NOT NULL FROM manga WHERE source_id IN (" +
                sourceIds.joinToString { "?" } + ")",
            *sourceIds.toTypedArray(),
        ) { Triple(getLong(0)!!, getLong(1)!!, getString(2)!!) to (getLong(3) == 1L) }
        return rows.groupBy(
            { (row, _) -> row.second to provider.getMangaDirName(row.third).lowercase() },
            { (row, favorite) -> row.first to favorite },
        )
    }

    /**
     * Sizes the list lacks: with no size index yet, the whole downloads folder is read once; else the folders whose
     * chapters it doesn't have (downloaded since the last index rebuild) are listed again. True when anything changed.
     */
    suspend fun measureMissing(series: List<ExplorerSeries>): Boolean = withContext(Dispatchers.IO) {
        if (!indexed()) {
            scan()
            return@withContext true
        }
        val missing = series.filter { !it.sizeKnown }
        if (missing.isEmpty()) return@withContext false
        missing.forEach { refreshSizes(it.ref) }
        true
    }

    /** Reads the whole downloads folder for the size index: after each download index rebuild. */
    suspend fun scan() = withContext(Dispatchers.IO) {
        working.withLock {
            val root = DownloadLocation.root(storageManager)?.uri?.toString() ?: return@withLock
            val scanned = SizeIndex.scan(files.fs, root, index.read()) ?: return@withLock
            index.write(scanned)
        }
        changed()
    }

    /** The download index rebuilt from disk (Mihon's "Reindex downloads"), and the size index after it. */
    fun reindex() = downloadCache.invalidateCache()

    /** Lists the folders [refs] again for the size index. */
    private suspend fun refreshSizes(vararg refs: FolderRef) {
        refs.forEach { ref ->
            val at = files.place(ref)
            val folder = at?.let { SizeIndex.folder(files.fs, it.uri, ref, index.read()?.of(ref)) }
            if (at == null || folder != null) index.update { it.with(ref, folder) }
        }
    }

    /** The library's series, each with its source's name, for Move to…'s picker; Local's take no downloads. */
    suspend fun library(): List<Pair<Manga, String>> = withContext(Dispatchers.IO) {
        mangaRepository.getFavorites().filterNot { it.isLocal() }.map { it to sourceManager.getOrStub(it.source).name }
    }

    /**
     * Move to…: each selection's downloads onto [target] as a migration onto it moves them ([MoveDownloadsToTarget.moveDownloads]):
     * exact matches merge onto listed chapters, the rest become rows labelled with the old source. No library change.
     */
    suspend fun moveTo(selections: List<ExplorerSelection>, target: Manga) = verb {
        val targetSource = sourceManager.getOrStub(target.source)
        val counts = DownloadCounts(copy = false)
        selections.forEach { selection ->
            val ref = selection.series.ref
            val origin = files.place(ref)
            if (origin == null) {
                counts.failed += selection.items.size
                return@forEach
            }
            val (targetDir, targetPlace) = migrate.targetFolder(target, targetSource)
            if (files.fs.sameFolder(origin.uri, targetPlace.uri)) return@forEach
            val batch = DownloadCounts(copy = false)
            files.withFolders(listOf(ref, targetPlace.ref)) {
                withContext(NonCancellable) {
                    try {
                        files.recover(origin, targetPlace)
                        val manga = selection.series.manga
                        val source = manga?.let { sourceManager.getOrStub(it.source) }
                        val entries = chapterEntries(origin) ?: throw IOException("Couldn't list $ref")
                        val dbDownloads = manga?.let {
                            migrate.downloads(it, chapterRepository.getChapterByMangaId(it.id), entries)
                        }.orEmpty()
                        val from = ExplorerOrigins.of(
                            place = origin,
                            title = selection.series.title,
                            entries = entries,
                            dbDownloads = dbDownloads,
                            selected = selection.chapters?.map { it.file },
                            // Two sources of one name are told apart by their language, as a migration does
                            sourceName = source?.let { if (it.name == targetSource.name) it.toString() else it.name },
                            sourceId = source?.id,
                            sourceLanguage = source?.language,
                            kept = manga?.let { NotOnSource.keptNow(it) }.orEmpty(),
                        )
                        if (from.downloads.isEmpty()) return@withContext
                        val keptGoing = manga?.let { m ->
                            NotOnSource.keptDeletes(m, source!!, from.downloads.keys.filter { it.id > 0 }, provider)
                        }
                        val moved = migrate.moveDownloads(
                            origin = from,
                            target = target,
                            targetSource = targetSource,
                            targetPlace = targetPlace,
                            copy = false,
                            chapterState = true,
                            end = null,
                            counts = batch,
                            beforeFiles = { plan ->
                                ExplorerOrigins.carried(plan).takeIf { it.isNotEmpty() }
                                    ?.let { chapterRepository.updateAll(it) }
                            },
                            resync = {
                                files.refresh(targetDir to target)
                                files.resyncFolder(ref)
                            },
                        )
                        if (manga != null && keptGoing != null) {
                            val became = moved.became(chapterRepository.getChapterByMangaId(target.id))
                            NotOnSource.onDownloadsDeleted(manga, keptGoing, downloadCache::addChapter, became)
                        }
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Failed to move the downloads of $ref" }
                        batch.failed = maxOf(batch.failed, selection.items.size - batch.placed)
                    } finally {
                        files.removeIfEmpty(ref)
                        if (batch.placed == 0) files.removeIfEmpty(targetPlace.ref)
                    }
                }
            }
            counts += batch
            refreshSizes(ref, targetPlace.ref)
        }
        say(downloadsMessage(context, counts))
    }

    /**
     * To Local: each selection's downloads into Local source's folder of the series' folder name, as one journaled
     * batch whose end makes the Local entry, puts it in the library and hands its chapters the downloads' states
     * ([LocalEnds]).
     */
    suspend fun toLocal(selections: List<ExplorerSelection>) = verb {
        var placed = 0
        var failed = 0
        selections.forEach { selection ->
            val ref = selection.series.ref
            val origin = files.place(ref)
            val localRoot = storageManager.getLocalSourceDirectory()
            if (origin == null || localRoot == null) {
                failed += selection.items.size
                return@forEach
            }
            val name = ref.series
            val localRef = FolderRef.local(name)
            files.withFolders(listOf(ref, localRef)) {
                withContext(NonCancellable) {
                    val made = localRoot.findFile(name) == null
                    val localDir =
                        localRoot.findFile(name)?.takeIf { it.isDirectory } ?: localRoot.createDirectory(name)
                    if (localDir == null) {
                        failed += selection.items.size
                        return@withContext
                    }
                    val local = Place(localRef, localDir.uri.toString())
                    var batchPlaced = 0
                    try {
                        files.recover(origin, local)
                        val entries = chapterEntries(origin) ?: throw IOException("Couldn't list $ref")
                        val wanted = selection.chapters?.mapTo(HashSet()) { collisionKey(it.file) }
                        val going = entries.filter { wanted == null || collisionKey(it) in wanted }
                        val taken = (files.fs.list(local.uri) as? Listing.Listed)?.nodes?.map { it.name }
                            ?: throw IOException("Couldn't list Local's $name")
                        val finals = ToLocalPlan.finals(going, taken)
                        val manga = selection.series.manga
                        val source = manga?.let { sourceManager.getOrStub(it.source) }
                        val chapterOf = manga?.let { m ->
                            migrate.downloads(m, chapterRepository.getChapterByMangaId(m.id), entries)
                                .entries.associate { (chapter, file) -> file to chapter }
                        }.orEmpty()
                        if (taken.none { it.substringBeforeLast('.').equals("cover", ignoreCase = true) }) {
                            manga?.let { writeCover(it, localDir) }
                        }
                        val keptGoing = manga?.let { m ->
                            NotOnSource.keptDeletes(m, source!!, going.mapNotNull(chapterOf::get), provider)
                        }
                        messages.progress(MoveProgress(0, finals.size, MoveKind.MOVE))
                        val outcomes = files.moves.move(
                            origin = origin,
                            target = local,
                            files = ToLocalPlan.moves(finals),
                            keep = false,
                            reserved = emptyList(),
                            series = null,
                            local = ToLocalPlan.end(name, finals, chapterOf),
                            onEach = { done, total -> messages.progress(MoveProgress(done, total, MoveKind.MOVE)) },
                            resync = { files.resyncFolder(ref) },
                        )
                        batchPlaced = outcomes.count { it == Outcome.PLACED }
                        failed += outcomes.size - batchPlaced
                        if (manga != null && keptGoing != null) {
                            val localChapters = mangaRepository.getMangaByUrlAndSourceId(name, LocalSource.ID)
                                ?.let { chapterRepository.getChapterByMangaId(it.id) }.orEmpty()
                            val became = ToLocalPlan.became(name, finals, chapterOf, localChapters)
                            NotOnSource.onDownloadsDeleted(manga, keptGoing, downloadCache::addChapter, became)
                        }
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Failed to move the downloads of $ref to Local" }
                        failed += selection.items.size
                    } finally {
                        messages.progress(null)
                        placed += batchPlaced
                        files.removeIfEmpty(ref)
                        if (made && batchPlaced == 0) {
                            if ((files.fs.list(local.uri) as? Listing.Listed)?.nodes?.isEmpty() ==
                                true
                            ) {
                                localDir.delete()
                            }
                        }
                    }
                }
            }
            refreshSizes(ref)
        }
        val numbers = NumberFormat.getIntegerInstance()
        say(
            listOfNotNull(
                context.pluralStringResource(MR.plurals.neiro_explorer_to_local_done, placed, numbers.format(placed))
                    .takeIf { placed > 0 },
                context.pluralStringResource(
                    MR.plurals.neiro_migration_downloads_not_moved,
                    failed,
                    numbers.format(failed),
                )
                    .takeIf { failed > 0 },
            ).joinToString(" · ").ifEmpty { null },
        )
    }

    /**
     * Delete: each selection's files, under its folder's lock; a whole series only the chapters it listed, so a
     * download that came after stays. A database series' chapters go as the app's own delete deletes them (its kept and
     * unmatched rows with their files, never a listed chapter's row), without Mihon's bookmark and category hold-back:
     * the user picked them. Files no chapter finds, and folders without a database series, are deleted by name. A
     * whole series whose folder goes with them loses its hidden rows' records too, as a series delete does.
     */
    suspend fun delete(selections: List<ExplorerSelection>) = verb {
        var deleted = 0
        selections.forEach { selection ->
            val ref = selection.series.ref
            val manga = selection.series.manga
            val source = manga?.let { sourceManager.getOrStub(it.source) }
            files.withFolders(listOf(ref)) {
                withContext(NonCancellable) {
                    val (rows, others) = selection.items.partition { it.chapter != null && manga != null }
                    if (rows.isNotEmpty() && manga != null && source != null) {
                        deleted += deleteChapters(manga, source, rows.map { it.chapter!! })
                    }
                    deleted += deleteByName(ref, others.map { it.file })
                    files.removeIfEmpty(ref)
                    if (selection.whole && manga != null && source != null && files.place(ref) == null) {
                        val rest = NotOnSource.keptDeletes(manga, source, provider)
                        NotOnSource.onDownloadsDeleted(manga, rest, downloadCache::addChapter)
                    }
                }
            }
            refreshSizes(ref)
        }
        val count = NumberFormat.getIntegerInstance().format(deleted)
        say(context.pluralStringResource(MR.plurals.neiro_explorer_deleted, deleted, count).takeIf { deleted > 0 })
    }

    /** `DownloadManager.deleteChapters`' steps for [chapters], without its hold-back. Call holding the folder's lock. */
    private suspend fun deleteChapters(manga: Manga, source: Source, chapters: List<Chapter>): Int {
        val kept = NotOnSource.keptDeletes(manga, source, chapters, provider)
        val (_, dirs) = kept.dirs ?: provider.findChapterDirs(chapters, manga, source)
        val gone = dirs.count { it.delete() }
        downloadCache.removeChapters(chapters, manga)
        NotOnSource.onDownloadsDeleted(manga, kept, downloadCache::addChapter)
        return gone
    }

    /** Deletes [names] in the folder [ref]. Call holding the folder's lock. */
    private suspend fun deleteByName(ref: FolderRef, names: List<String>): Int {
        if (names.isEmpty()) return 0
        val at = files.place(ref) ?: return 0
        val gone = names.count { files.fs.delete(at.uri, it) }
        files.resyncFolder(ref)
        return gone
    }

    /** The chapter entries (folders and cbz) of the folder at [place]; null when it couldn't be listed. */
    private fun chapterEntries(place: Place): List<String>? =
        (files.fs.list(place.uri) as? Listing.Listed)?.nodes?.filter(SizeIndex::isChapter)?.map { it.name }

    /** The series' cover (its own, else the cached one) as Local's `cover.jpg` in [dir]. */
    private fun writeCover(manga: Manga, dir: UniFile) {
        try {
            val cover = coverCache.getCustomCoverFile(manga.id).takeIf { it.exists() }
                ?: coverCache.getCoverFile(manga.thumbnailUrl)?.takeIf { it.exists() }
                ?: return
            val file = dir.createFile("cover.jpg") ?: return
            file.openOutputStream().use { out -> cover.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "No cover for the Local entry of ${manga.title}" }
        }
    }

    /** Runs a verb after the sweep, one at a time, then says the list changed. */
    private suspend fun verb(block: suspend () -> Unit) = withContext(Dispatchers.IO) {
        try {
            files.awaitSweep()
            working.withLock { block() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Downloads explorer verb failed" }
        } finally {
            changed()
        }
    }

    private fun say(text: String?) {
        text?.let { messages.messages.trySend(MigrationMessage(it)) }
    }
}
