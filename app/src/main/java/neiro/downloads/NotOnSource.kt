package neiro.downloads

import android.app.Application
import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.bgm.ChapterAudioSupport
import neiro.library.SeriesKey
import neiro.migration.DownloadFolders
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterRemoteUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.history.model.History
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.TreeSet

@ContributesTo(AppScope::class)
interface NotOnSourceGraph {
    val keptChapters: KeptChapters
    val chapterRepository: ChapterRepository
    val mangaRepository: MangaRepository
    val downloadManager: DownloadManager
    val seriesFiles: SeriesFiles
    val downloadProvider: DownloadProvider
    val getManga: GetManga
    val storageManager: StorageManager
    val downloadCache: DownloadCache
    val libraryPreferences: LibraryPreferences
    val sourceManager: SourceManager
    val historyRepository: HistoryRepository
    val folderListing: FolderListing
    val chapterFiles: ChapterFiles
}

/** What a delete the user asked for does with a title's kept rows, worked out before anything is deleted. */
class KeptDeletes internal constructor(
    /**
     * The series folder and the files to delete, as [KeptFiles] gives them (a listed chapter never takes a kept file);
     * null when the title has no kept rows, and Mihon's lookup decides.
     */
    val dirs: Pair<UniFile?, List<UniFile>>?,
    /** Each kept chapter being deleted with its file, null when it has none. */
    internal val kept: Map<Chapter, UniFile?> = emptyMap(),
    /**
     * The folders named as a deleted chapter may name its download, which Mihon's cache update drops by name, so they
     * go back into the cache while they are there.
     */
    internal val sameNamed: List<UniFile> = emptyList(),
    internal val seriesDir: UniFile? = null,
    /** Whether a chapter without a file surely has no download: the storage could be read. */
    internal val missingIsGone: Boolean = false,
    /** All the series' downloads go, and with them the hidden rows. */
    internal val wholeSeries: Boolean = false,
) {
    /** Which file is whose couldn't be read, so none is deleted. */
    internal val isUnknown: Boolean get() = dirs != null && dirs.first == null && !missingIsGone

    /** As these, for the kept chapters [ids] alone: any other keeps its row, whatever became of its file. */
    internal fun only(ids: Set<Long>) = KeptDeletes(
        dirs,
        kept.filterKeys { it.id in ids },
        sameNamed,
        seriesDir,
        missingIsGone,
        wholeSeries,
    )

    companion object {
        val NONE = KeptDeletes(dirs = null)
    }
}

/**
 * [SyncChaptersWithSource]'s removed chapters: all of them for Mihon's read and bookmark carry-over, but only
 * [deletedIds] leave the database. Chapters kept on an earlier refresh and still kept are left out entirely, so a
 * refresh that changes nothing else stays a no-op.
 */
class RemovedChapters(chapters: List<Chapter>, val deletedIds: List<Long>) : List<Chapter> by chapters

/**
 * One chapter refresh's kept rows, made by [NotOnSource.refresh] before Mihon's rename loop, which asks [holdsBack];
 * [removed] takes Mihon's removed chapters after the loop.
 */
class KeptRefresh internal constructor(
    private val manga: Manga,
    private val dbChapters: List<Chapter>,
    private val listed: List<Chapter>,
    /** The title's records when the refresh started. */
    private val stored: Map<String, KeptRow> = emptyMap(),
    /** The removed rows that stay, each with the record it gets. */
    private val kept: Map<Chapter, KeptRow> = emptyMap(),
    /** The URLs of the rows kept before this refresh. */
    private val previous: Set<String> = emptySet(),
    /** The download index after the refresh's renames, when a pending kept row has a file there. */
    private val files: KeptFiles? = null,
    private val provider: DownloadProvider? = null,
    private val local: Boolean = false,
    /** The URLs of kept rows the source lists again whose own download couldn't take the name Mihon finds. */
    private val held: Set<String> = emptySet(),
    /**
     * The download index wasn't built from a listing of the downloads folder (storage unreadable), so it can't tell
     * which removed rows have a download: none leaves the database, and the next refresh decides.
     */
    private val deferred: Boolean = false,
    /**
     * Kept rows whose download was renamed onto a chapter new to the list, by that chapter's URL: the chapter takes
     * the row's state when it is inserted ([writing]).
     */
    private val merged: Map<String, Chapter> = emptyMap(),
) {
    /**
     * Whether Mihon's rename of [old]'s download to [new]'s name waits: it would move a pending kept row's file, or
     * land on one, or [old] is a kept row listed again whose lookup finds another chapter's file. Without a pending or
     * relisted kept row, Mihon's renames are its own.
     */
    fun holdsBack(old: Chapter, new: Chapter): Boolean {
        if (old.url in held) {
            logcat(LogPriority.WARN) { "Download rename held back for a relisted kept chapter: ${new.name}" }
            return true
        }
        val files = files ?: return false
        val provider = provider ?: return false
        // Mihon's lookup: the first valid name that exists
        val file = files.mihonFile(old)
        val held = files.isKept(file) ||
            (file?.let { listOf(it.isCbz) } ?: listOf(false, true)).any { files.isKept(provider.fileName(new, it)) }
        if (held) logcat(LogPriority.WARN) { "Download rename held back for a kept chapter: ${new.name}" }
        return held
    }

    /** The records [removed] worked out, written with the refresh's chapter rows ([writing]) or by [removed]. */
    private var records: ((Map<String, KeptRow>) -> Map<String, KeptRow>)? = null

    /**
     * Mihon's [removed] chapters once its loop is done, the kept rows' source order changes added to [updated]. The
     * records are written with the refresh's database write ([writing]), in one transaction; when the refresh writes no
     * chapter rows (Mihon returns before its write when nothing was added, removed or updated), here, on their own.
     */
    suspend fun removed(removed: List<Chapter>, updated: MutableList<ChapterRemoteUpdate>): RemovedChapters {
        if (local) return RemovedChapters(removed, removed.map { it.id })
        val keptIds = kept.keys.mapTo(HashSet()) { it.id }
        val urls = listed.mapTo(HashSet()) { it.url }
        val rows = dbChapters.mapTo(HashSet()) { it.url }
        val change = { stored: Map<String, KeptRow> ->
            // Unless the source lists the chapter again, as stored when hidden (only an index rebuild hides or
            // restores, also while this refresh runs) or without a row this refresh saw (restored meanwhile)
            stored.filter { (url, row) -> url !in urls && (row.hidden != null || url !in rows) } +
                kept.entries.mapNotNull { (chapter, row) ->
                    val record = stored[chapter.url] ?: return@mapNotNull chapter.url to row
                    if (record.hidden !=
                        null
                    ) {
                        null
                    } else {
                        chapter.url to record.copy(pending = row.pending, file = row.file)
                    }
                }
        }
        updated += orders()
        val result = RemovedChapters(
            chapters = removed.filterNot { it.id in keptIds && it.url in previous },
            deletedIds = if (deferred) emptyList() else removed.map { it.id }.filterNot { it in keptIds },
        )
        val writesRows = result.isNotEmpty() || updated.isNotEmpty() || listed.any { it.url !in rows }
        if (change(stored) == stored) {
            // Nothing to write, unless an index rebuild changed them meanwhile, which a later refresh takes up
        } else if (writesRows) {
            records = change
        } else {
            NotOnSource.graph().keptChapters.update(SeriesKey.of(manga), change)
        }
        return result
    }

    /**
     * [repository], whose [ChapterRepository.updateFromRemote] (the refresh's one database write) writes the records
     * [removed] worked out in the same transaction. A chapter new to the list that a kept row's download was renamed
     * onto takes, as it is inserted, what a listed chapter keeps of the row leaving the database: read state, bookmark,
     * progress, fetch date and history.
     */
    fun writing(repository: ChapterRepository): ChapterRepository = object : ChapterRepository by repository {
        override suspend fun updateFromRemote(
            removedIds: List<Long>,
            added: List<Chapter>,
            updated: List<ChapterRemoteUpdate>,
        ): List<Chapter> {
            val change = records
            val removing = removedIds.toHashSet()
            val carried = merged.filterValues { it.id in removing }
            if (change == null && carried.isEmpty()) return repository.updateFromRemote(removedIds, added, updated)
            val graph = NotOnSource.graph()
            val store = graph.keptChapters
            return store.transaction {
                if (change != null) store.update(SeriesKey.of(manga), change)
                // Read before the delete takes it along
                val history = if (carried.isEmpty()) {
                    emptyList()
                } else {
                    graph.historyRepository.getHistoryByMangaId(
                        manga.id,
                    )
                }
                val inserted = repository.updateFromRemote(
                    removedIds,
                    added.map { new -> carried[new.url]?.let { new.carrying(it) } ?: new },
                    updated,
                )
                NotOnSource.carryHistory(
                    inserted.mapNotNull { new -> carried[new.url]?.let { it.id to new.id } }.toMap(),
                    history,
                    graph,
                )
                inserted
            }.also { records = null }
        }
    }

    /** This new chapter with [row]'s state on top of what Mihon's carry-over gave it. */
    private fun Chapter.carrying(row: Chapter): Chapter {
        val state = NotOnSourcePlan.carried(this, row.read, row.bookmark, row.lastPageRead)
        return copy(
            read = state?.read ?: read,
            bookmark = state?.bookmark ?: bookmark,
            lastPageRead = state?.lastPageRead ?: lastPageRead,
            dateFetch = row.dateFetch,
        )
    }

    /**
     * The source order changes of the kept rows: a numbered one sits next to its nearest listed chapter by number, any
     * other stays under the listed chapter it was under, which moves when new chapters come.
     */
    private fun orders(): List<ChapterRemoteUpdate> {
        val anchors by lazy {
            val orders = listed.associate { it.url to it.sourceOrder }
            dbChapters.mapNotNull { chapter -> orders[chapter.url]?.let { chapter.sourceOrder to it } }
        }
        return kept.keys.mapNotNull { chapter ->
            val order = NotOnSourcePlan.keptOrder(chapter, listed)
                ?: NotOnSourcePlan.anchoredOrder(chapter.sourceOrder, anchors)
            if (order == null || order == chapter.sourceOrder) null else chapter.remoteUpdate(order)
        }
    }

    private fun Chapter.remoteUpdate(order: Long) = ChapterRemoteUpdate(
        id = id,
        name = name,
        volume = volume,
        number = number,
        scanlators = scanlators,
        language = language,
        contentAccess = contentAccess,
        note = note,
        thumbnail = thumbnail,
        stats = stats,
        hasMusic = hasMusic,
        dateUpload = dateUpload,
        sourceOrder = order,
        memo = memo,
    )
}

/** The hooks in Mihon's chapter refresh, download index, downloads, reader and chapter lists. */
object NotOnSource {

    private val appGraph: NotOnSourceGraph by lazy { Injekt.get<Application>().metroGraph<NotOnSourceGraph>() }

    /** Replaced by tests. */
    internal var graph: () -> NotOnSourceGraph = { appGraph }

    /**
     * Runs a reconcile of a title's folder holding its lock when nothing works in it now (no lock held, no open
     * journal); false when busy ([neiro.migration.DownloadFiles.ifIdle]).
     */
    internal var ifIdle: suspend (Manga, suspend () -> Unit) -> Boolean = { manga, block ->
        neiro.migration.migrationGraph().downloadFiles.ifIdle(manga, block)
    }

    /** The store of the kept rows. */
    val store: KeptChapters
        get() = graph().keptChapters

    /**
     * [manga]'s kept rows in its chapter list (hidden ones left out) by chapter URL, from the store's copy, for the
     * synchronous readers; none when they can't be read. Not for the main thread, as it may wait for the database.
     */
    fun kept(manga: Manga): Map<String, KeptRow> = guarded(emptyMap()) { store.shown(manga) }

    /** As [kept], from the table: for code that decides from the records. */
    internal suspend fun keptNow(manga: Manga): Map<String, KeptRow> =
        store.of(SeriesKey.of(manga)).filterValues { it.hidden == null }

    /**
     * Those of [chapters], [manga]'s, that its source listed the last time: one that is handed the others too could give
     * them back as its own.
     */
    suspend fun listed(manga: Manga, chapters: List<Chapter>): List<Chapter> {
        if (chapters.isEmpty()) return chapters
        val kept = keptNow(manga)
        return chapters.filter { it.url !in kept }
    }

    /**
     * Called by the chapter refresh before it changes anything (Mihon's rename loop, the database), with the rows before
     * the refresh ([dbChapters]) and every chapter the source lists ([listed]). Decides from the download index alone
     * (only [onIndexRebuilt] compares with the storage), does the refresh's file work while every download still has
     * the name of its row in the database, then returns what the loop and the rest of the refresh need.
     *
     * A row kept before stays: only an index rebuild hides it. A row the source drops now stays when the index has a
     * download for it, as [KeptFiles] gives it; a listed chapter's file is its own, and the old row goes as in Mihon. A
     * kept download whose exact chapter ([ChapterIdentity.pairs]) the source lists without a download (re-uploaded
     * under a new URL, or listed again after a migration brought the row) is renamed onto that chapter when nothing
     * else has or takes that name, and its row goes: a queued download of that chapter is cancelled first, and the
     * chapter takes the row's read state, bookmark, progress and history (one listed before by [carry], one new to the
     * list as it is inserted, [KeptRefresh.writing]). Every other kept download takes the name
     * only its own URL gives ([ownName]), by one lookup of that file, so no later chapter of the same name can share,
     * take or overwrite it; a rename that can't happen now (storage unreadable, name taken) is pending, and tried again
     * on each refresh. A kept row the source lists again is a listed chapter, its download handed back to Mihon's
     * lookup by [relist]. An empty source list never gets here (Mihon throws first), and a short one adds nothing to
     * rename onto, so it can only keep rows, never move files. While the index wasn't built from a listing of the
     * downloads folder, no removed row leaves the database.
     */
    suspend fun refresh(manga: Manga, source: Source, dbChapters: List<Chapter>, listed: List<Chapter>): KeptRefresh {
        if (source.isLocal()) return KeptRefresh(manga, dbChapters, listed, local = true)
        val urls = listed.mapTo(HashSet()) { it.url }
        val stored = graph().keptChapters.of(SeriesKey.of(manga))
        val previous = stored.filterValues { it.hidden == null }
        val removed = dbChapters.filter { it.url !in urls }
        val relisted = dbChapters.filter { it.url in previous && it.url in urls }
        if (removed.isEmpty() && relisted.isEmpty()) {
            return KeptRefresh(manga, dbChapters, listed, stored = stored, previous = previous.keys)
        }

        val graph = graph()
        val provider = graph.downloadProvider
        graph.downloadCache.awaitIndex()
        val deferred = !graph.downloadCache.rootListed
        if (deferred) logcat(LogPriority.WARN) { "Downloads not indexed, removed chapters wait: ${manga.title}" }
        val index = TitleIndex(manga, source, graph, graph.chapterFiles.of(manga))
        val rows = dbChapters.associateBy { it.url }
        val mihonNames = mihonNames(rows, listed, provider)
        val held = relist(relisted, mihonNames, index, graph)

        // Listed chapters as their downloads are named before Mihon's loop: their row, or the new chapter
        val named = listed.map { rows[it.url] ?: it }
        val files = index.keptFiles(named, removed.associateWith { previous[it.url] })
        val downloaded = removed.mapNotNull { chapter -> files.fileOf(chapter)?.let { chapter to it } }.toMap()

        // Any listed chapter without a download takes its exact match, so a chapter listed again merges
        val pairs = ChapterIdentity.pairs(downloaded.keys.toList(), listed)
            .filterValues { new -> files.mihonFile(new) == null && rows[new.url]?.let(files::mihonFile) == null }
            // Mihon's rename takes the first file it finds by name, which may be a listed chapter's
            .filterKeys { old -> files.mihonFile(old).equals(downloaded.getValue(old), ignoreCase = true) }
        val newNames = pairs.mapValues { (_, new) -> provider.fileName(new, cbz = false) }
        val renamed = HashSet<Chapter>()
        val merged = HashMap<String, Chapter>()
        // Nor onto a name Mihon's loop renames a listed chapter's download to
        val taken = (index.names + mihonNames).filterTo(HashSet()) { index.files[it] == null }
        for (old in NotOnSourcePlan.withoutCollisions(newNames, taken)) {
            val oldName = downloaded.getValue(old)
            val listedRow = rows[pairs.getValue(old).url]
            // Its download would land on the file, or fail on it
            listedRow?.let { graph.downloadManager.getQueuedDownloadOrNull(it.id) }
                ?.let { graph.downloadManager.cancelQueuedDownloads(listOf(it)) }
            index.keeping(old, oldName) {
                graph.downloadManager.renameChapter(source, manga, old, pairs.getValue(old))
            }
            // The rename changes the index only when it worked; a move it waited for may have taken the file away
            val isRenamed = index.files.of(pairs.getValue(old).url).isNotEmpty() ||
                (index.find(oldName) == null && index.find(newNames.getValue(old)) != null)
            if (!isRenamed) continue
            renamed += old
            if (listedRow != null) {
                guarded(Unit) { carry(manga, old, listedRow, graph) }
            } else {
                merged[pairs.getValue(old).url] = old
            }
        }

        // Files in another folder, as after a source migrator, are the chapters' that are listed now, too
        val elsewhere = ChapterIdentity.pairs(removed.filter { it !in downloaded }, listed)
        provider.neiroIndex
            .chaptersMoved(SeriesKey.of(manga), elsewhere.entries.associate { (old, new) -> old.url to new.url })

        val kept = HashMap<Chapter, KeptRow>()
        removed.filter { it !in renamed && (it.url in previous || it in downloaded) }.forEach { chapter ->
            val record = previous[chapter.url]
            val file = downloaded[chapter]
            // Kept before but not in the index: as it was, until an index rebuild
            val pending = if (file == null) record?.pending == true else !ownName(manga, chapter, file, index, graph)
            // A file under a name not its own ([KeptRow.file]) has its own name once renamed
            kept[chapter] = (record ?: KeptRow()).copy(
                pending = pending,
                file = record?.file?.takeIf { file == null || pending },
            )
        }
        val after = if (kept.values.any { it.pending }) index.keptFiles(named, kept) else null
        return KeptRefresh(
            manga,
            dbChapters,
            listed,
            stored,
            kept,
            previous.keys,
            after,
            provider,
            held = held,
            deferred = deferred,
            merged = merged,
        )
    }

    /**
     * [row]'s read state, bookmark, progress and history onto [onto], an already listed chapter its download merged onto,
     * before the row leaves the database: its state by [NotOnSourcePlan.carried], the later read time and both read
     * times added up.
     */
    internal suspend fun carry(manga: Manga, row: Chapter, onto: Chapter, graph: NotOnSourceGraph) {
        NotOnSourcePlan.carried(onto, row.read, row.bookmark, row.lastPageRead)
            ?.let { graph.chapterRepository.update(it) }
        carryHistory(mapOf(row.id to onto.id), graph.historyRepository.getHistoryByMangaId(manga.id), graph)
    }

    /**
     * Each row's history onto the chapter it became ([rows]: row id to chapter id), out of [history] (the rows' and the
     * chapters' entries, read before the rows leave the database, which takes their history along): the later read
     * time, both read times added up.
     */
    internal suspend fun carryHistory(rows: Map<Long, Long>, history: List<History>, graph: NotOnSourceGraph) {
        rows.forEach { (rowId, ontoId) ->
            val moved = history.firstOrNull { it.chapterId == rowId } ?: return@forEach
            val readAt = listOfNotNull(moved.readAt, history.firstOrNull { it.chapterId == ontoId }?.readAt)
                .maxOrNull() ?: return@forEach
            graph.historyRepository.upsertHistory(HistoryUpdate(ontoId, readAt, moved.readDuration))
        }
    }

    /** The names Mihon's loop renames listed chapters' downloads to, without `.cbz`, [rows] being the database's. */
    private fun mihonNames(rows: Map<String, Chapter>, listed: List<Chapter>, provider: DownloadProvider) =
        listed.mapNotNullTo(HashSet()) { new ->
            val row = rows[new.url] ?: return@mapNotNullTo null
            if (provider.isChapterDirNameChanged(row, new)) provider.fileName(new, cbz = false) else null
        }

    /**
     * Kept rows the source lists again ([relisted]) are listed chapters from now on, whose download Mihon finds by its
     * first valid name. One under its own name (chapter name hashing since turned off) moves to that name when the
     * index has none of its shared names and Mihon's loop renames nothing onto it; otherwise the lookup would find
     * another chapter's file, so Mihon's rename of it waits. Returns the URLs whose rename waits.
     */
    private suspend fun relist(
        relisted: List<Chapter>,
        mihonNames: Set<String>,
        index: TitleIndex,
        graph: NotOnSourceGraph,
    ): Set<String> {
        val provider = graph.downloadProvider
        val held = HashSet<String>()
        for (chapter in relisted) {
            val own = provider.ownNames(chapter)
            if (provider.validNames(chapter).first() in own) continue
            val file = own.firstNotNullOfOrNull(index::find) ?: continue
            val shared = provider.validNames(chapter).filterNot { it in own }
            val name = graph.chapterFiles.namer(index.manga)(chapter, null)
            if (name in own) continue
            val free = name !in mihonNames && shared.none { index.find(it) != null }
            if (!free || !index.rename(chapter, file, name::withCbz)) {
                logcat(LogPriority.WARN) { "Relisted kept download keeps its own name: $file" }
                held += chapter.url
            }
        }
        return held
    }

    /**
     * Gives [chapter]'s kept download [file] (as the index names it) the name only its URL gives (chapter name hashing
     * on, `.cbz` kept), with the index updated; true when it has such a name now. False when it couldn't move: never
     * onto an existing file, and the next refresh tries again.
     */
    private suspend fun ownName(
        manga: Manga,
        chapter: Chapter,
        file: String,
        index: TitleIndex,
        graph: NotOnSourceGraph,
    ): Boolean {
        val provider = graph.downloadProvider
        if (provider.ownNames(chapter).any { it.equals(file, ignoreCase = true) }) return true
        val disallowNonAscii = graph.libraryPreferences.disallowNonAsciiFilenames.get()
        val moved = index.rename(chapter, file) { cbz -> provider.ownFileName(chapter, cbz, disallowNonAscii) }
        if (!moved) logcat(LogPriority.WARN) { "Kept download not renamed yet: $file of ${manga.title}" }
        return moved
    }

    /**
     * One title's download index as a refresh reads and changes it. The storage is touched only by renames: the series
     * folder and the renamed file are looked up by name, never listed.
     */
    private class TitleIndex(
        val manga: Manga,
        private val source: Source,
        private val graph: NotOnSourceGraph,
        files: FolderFiles,
    ) {
        private val key = graph.downloadProvider.folderKey(manga, source)

        /** Whose the files are. */
        var files = files
            private set

        /** The indexed names, a cbz file's without `.cbz`. */
        var names: Set<String> = emptySet()
            private set
        private var lookup: (String) -> String? = { null }
        private var dir: UniFile? = null
        private var dirLooked = false

        init {
            reread()
        }

        private fun reread() {
            names = graph.downloadCache.chapterDirNames(manga.title, manga.source).orEmpty()
                .mapTo(HashSet()) { it.withoutCbz }
            lookup = nameLookup(names)
            files = graph.downloadProvider.neiroIndex.folder(key)
        }

        /** The index's name for [name] in any case, `.cbz` left out, or null. */
        fun find(name: String): String? = lookup(name.withoutCbz)

        fun keptFiles(listed: List<Chapter>, kept: Map<Chapter, KeptRow?>) =
            KeptFiles(listed, kept, graph.downloadProvider, files, SeriesKey.of(manga), ::find)

        private suspend fun dir(): UniFile? {
            if (!dirLooked) {
                dirLooked = true
                dir = guarded(null) { graph.downloadProvider.findMangaDir(manga.title, source) }
            }
            return dir
        }

        /**
         * Renames [chapter]'s download [file] (an indexed name) to [to] of whether it is a cbz file, when nothing has
         * that name; true when it did, the index updated. Holds the series' folder lock: a move plans its files' names
         * and counts on nothing else changing them.
         */
        suspend fun rename(chapter: Chapter, file: String, to: (cbz: Boolean) -> String): Boolean = guarded(false) {
            DownloadFolders.series(graph.downloadProvider, source, manga.title) { renameLocked(chapter, file, to) }
        }

        private suspend fun renameLocked(chapter: Chapter, file: String, to: (cbz: Boolean) -> String): Boolean {
            val dir = dir() ?: return false
            val folder = dir.findFile(file)
            val cbz = dir.findFile("$file.cbz")
            // The index has one name for both, so which one is the chapter's isn't known
            if (folder != null && cbz != null) return false
            val found = folder ?: cbz ?: return false
            val original = found.name ?: return false
            val name = to(original.isCbz)
            // Looked up on the storage too: a storage provider renames onto a taken name as "name (1)"
            if (find(name) != null || dir.findFile(name) != null) return false
            val entries = graph.downloadProvider.neiroIndex
            entries.change(key, mapOf(name to manga.address(chapter)))
            // Landed under another name, which no chapter finds: undone
            if (!found.renameExactly(name)) {
                entries.change(key, remove = listOf(name))
                return false
            }
            keeping(chapter, file) {
                graph.downloadCache.removeChapter(chapter, manga)
                entries.change(key, remove = listOf(file))
                graph.downloadCache.addChapter(name, dir, manga)
            }
            return true
        }

        /**
         * Runs [change], which updates the index as Mihon's cache does (taking out every name [chapter] may have), then
         * puts back the names it took out other than [gone], which are other files' ([change] may have waited for a
         * move, which took names out as their files went: those stay out).
         */
        suspend fun keeping(chapter: Chapter, gone: String, change: suspend () -> Unit) {
            val before = names
            change()
            reread()
            val dropped = graph.downloadProvider.validNames(chapter).map { it.withoutCbz }.distinct()
                .filter { it in before && it !in names && !it.equals(gone.withoutCbz, ignoreCase = true) }
            if (dropped.isEmpty()) return
            val dir = dir() ?: return
            dropped.filter { dir.findFile(it) != null || dir.findFile("$it.cbz") != null }
                .forEach { graph.downloadCache.addChapter(it, dir, manga) }
            reread()
        }
    }

    /**
     * Called once the download index has been rebuilt from the storage, the one place kept rows are compared with it:
     * a kept row whose file the index doesn't have leaves its chapter list, its record kept hidden (read, bookmark,
     * progress), and a hidden row whose file the index has comes back as it was. Titles whose series folder the index
     * doesn't have (storage unreadable, sources not loaded yet, a title whose folder has another name) are left alone,
     * and so are titles whose folder something works in now ([ifIdle]: a match or migration renaming its files, a
     * recovery, a download finishing): the index may have listed it half way, and the next rebuild looks again. Each
     * title's records and rows are read under its folder lock, after any such work ended.
     */
    suspend fun onIndexRebuilt(cache: DownloadCache) = guarded(Unit) {
        val graph = graph()
        guarded(Unit) { graph.chapterFiles.lookAtAll() }
        graph.keptChapters.all().keys.forEach { title ->
            guarded(Unit) {
                // Records go with their title (the table's triggers), so one without it is a restore still running
                val manga = graph.mangaRepository.getMangaByUrlAndSourceId(title.url, title.source) ?: return@guarded
                val idle = ifIdle(manga) {
                    val records = graph.keptChapters.of(title)
                    val chapters = graph.chapterRepository.getChapterByMangaId(manga.id)
                    reconcile(manga, records, chapters, cache.chapterDirNames(manga.title, manga.source), graph)
                }
                if (!idle) {
                    logcat(LogPriority.INFO) { "Kept chapters of ${manga.title} not compared: its folder is busy" }
                }
            }
        }
        guarded(Unit) { afterRebuild() }
    }

    /** Runs after each rebuild's comparison: the downloads explorer reads the folder's sizes again. */
    internal var afterRebuild: () -> Unit = { neiro.explorer.explorerGraph().downloadsExplorer.indexRebuilt() }

    /**
     * [onIndexRebuilt] for one title, [records] being its kept rows, [chapters] its rows and [names] its indexed files.
     *
     * Each shown record with a row is decided by whether that row has a file, as [KeptFiles] gives it: without one the
     * row goes and the record is hidden, in one transaction. A hidden record without a row comes back when the index has
     * a file for it that no shown row has: under its own name, or, rename still pending, under a shared one no listed
     * chapter finds; the row and the shown record are written together. A shown record without a row (restored from a
     * backup whose chapters didn't have it) is left as it is; counts skip it ([markedCount]).
     */
    private suspend fun reconcile(
        manga: Manga,
        records: Map<String, KeptRow>,
        chapters: List<Chapter>,
        names: Set<String>?,
        graph: NotOnSourceGraph,
    ) {
        names ?: return
        val urls = chapters.mapTo(HashSet()) { it.url }
        val provider = graph.downloadProvider
        val find = nameLookup(names.map { it.withoutCbz })
        val lookup = { name: String -> find(name.withoutCbz) }
        val known = graph.chapterFiles.of(manga)
        val listed = chapters.filter { it.url !in records }
        val withRows = chapters.filter { it.url in records }
        val files =
            KeptFiles(listed, withRows.associateWith { records[it.url] }, provider, known, SeriesKey.of(manga), lookup)
        val (stay, gone) = withRows.partition { files.fileOf(it) != null }
        val taken = stay.mapNotNullTo(TreeSet(String.CASE_INSENSITIVE_ORDER)) { files.fileOf(it) }
        val hidden = records.mapNotNull { (url, row) ->
            row.hidden?.takeIf { url !in urls }?.let { it.chapter(manga.id, url) to row }
        }
        // A pending one takes a file as a row dropped just now does
        val back = KeptFiles(
            listed,
            hidden.associate { (chapter, row) -> chapter to row.takeUnless { it.pending } },
            provider,
            known,
            SeriesKey.of(manga),
            lookup,
        )
        val returning = hidden.map { it.first }.filter { chapter -> back.fileOf(chapter)?.let { it !in taken } == true }
        val key = SeriesKey.of(manga)
        val store = graph.keptChapters

        if (gone.isNotEmpty()) {
            val deleted = store.transaction {
                val ids = ArrayList<Long>()
                // Only rows whose record is still shown go (a refresh may have changed them meanwhile)
                store.update(key) { stored ->
                    ids.clear()
                    stored + gone.mapNotNull { chapter ->
                        stored[chapter.url]?.takeIf { it.hidden == null }?.let {
                            ids += chapter.id
                            chapter.url to it.copy(hidden = HiddenRow.of(chapter))
                        }
                    }
                }
                if (ids.isNotEmpty()) graph.chapterRepository.updateFromRemote(ids, emptyList(), emptyList())
                ids
            }
            if (deleted.isNotEmpty()) {
                logcat { "Kept chapters out of the list, files not found: ${deleted.size} of ${manga.title}" }
            }
        }

        if (returning.isEmpty()) return
        val restored = store.transaction {
            // A URL that has a row meanwhile isn't added twice and keeps its record: a refresh drops the record when
            // the source lists the chapter again
            val added = graph.chapterRepository.updateFromRemote(emptyList(), returning, emptyList())
                .mapTo(HashSet()) { it.url }
            if (added.isNotEmpty()) {
                store.update(key) { stored ->
                    stored.mapValues { (url, row) -> if (url in added) row.copy(hidden = null) else row }
                }
            }
            added
        }
        if (restored.isNotEmpty()) logcat { "Kept chapters back in the list: ${restored.size} of ${manga.title}" }
    }

    /**
     * The reader's pages of a marked [chapter]: from its own download, never a listed chapter's of the same name, and
     * never from the source, which can't serve it; an error when it has no download.
     */
    suspend fun pageLoader(
        context: Context,
        manga: Manga,
        source: Source,
        chapter: Chapter,
        chapterAudio: ChapterAudioSupport,
    ): PageLoader {
        val file = guarded(null) { download(manga, source, chapter) }
            ?: error(context.stringResource(MR.strings.neiro_not_on_source_not_downloaded))
        return KeptPageLoader(context, file, chapterAudio)
    }

    /** A marked [chapter]'s download, as [KeptFiles] gives it. */
    internal suspend fun download(manga: Manga, source: Source, chapter: Chapter): UniFile? {
        val graph = graph()
        val kept = keptNow(manga)
        val folder = graph.downloadProvider.findMangaDir(manga.title, source)?.let { SeriesFolder.of(it) }
            ?: return null
        val files = folder.keptFiles(manga, graph.chapterRepository.getChapterByMangaId(manga.id), kept)
        return files.fileOf(chapter)?.let(folder::find)
    }

    /** This folder of [manga], its [rows] split as [KeptFiles] takes them: the listed ones, and the [kept] ones. */
    private suspend fun SeriesFolder.keptFiles(manga: Manga, rows: List<Chapter>, kept: Map<String, KeptRow>) =
        keptFiles(
            rows.filterNot { it.url in kept },
            rows.filter { it.url in kept }.associateWith { kept[it.url] },
            graph().downloadProvider,
            graph().chapterFiles.look(manga, names),
            SeriesKey.of(manga),
        )

    /**
     * [manga]'s files as [KeptFiles] gives them, for migration: [rows] are its chapters, [names] its series folder's
     * entries, [kept] its kept rows when they were read already.
     */
    internal suspend fun files(
        manga: Manga,
        rows: List<Chapter>,
        names: Collection<String>,
        kept: Map<String, KeptRow>? = null,
    ): KeptFiles {
        val kept = kept ?: keptNow(manga)
        return KeptFiles(
            listed = rows.filterNot { it.url in kept },
            kept = rows.filter { it.url in kept }.associateWith { kept[it.url] },
            provider = graph().downloadProvider,
            files = graph().chapterFiles.look(manga, names.toSet()),
            series = SeriesKey.of(manga),
            stored = nameLookup(names),
        )
    }

    /** [chapters] without the marked ones: for downloads to queue and for deletions the user didn't ask for. */
    fun withoutMarked(manga: Manga, chapters: List<Chapter>): List<Chapter> {
        val kept = kept(manga)
        return if (kept.isEmpty()) chapters else chapters.filterNot { it.url in kept }
    }

    /**
     * [deleting] with the marked ones Mihon's delete settings would hold back (bookmarked, read in an excluded
     * category): every automatic delete leaves marked chapters out before it gets here, so a marked one is the
     * user's own choice.
     */
    fun withMarked(manga: Manga, chapters: List<Chapter>, deleting: List<Chapter>): List<Chapter> {
        val kept = kept(manga)
        if (kept.isEmpty() || deleting.size == chapters.size) return deleting
        val ids = deleting.mapTo(HashSet()) { it.id }
        return chapters.filter { it.id in ids || it.url in kept }
    }

    /**
     * Before the user deletes [chapters]' downloads: their files as [KeptFiles] gives them when [manga] has kept rows,
     * for the delete and [onDownloadsDeleted].
     */
    suspend fun keptDeletes(
        manga: Manga,
        source: Source,
        chapters: List<Chapter>,
        provider: DownloadProvider,
    ): KeptDeletes {
        if (chapters.isEmpty()) return KeptDeletes.NONE
        // Without knowing which file is whose, a delete by name could take a kept file: nothing is deleted
        val nothing = KeptDeletes(dirs = null to emptyList())
        val kept = guarded(null) { keptNow(manga) } ?: return nothing
        if (kept.isEmpty()) return KeptDeletes.NONE
        return guarded(nothing) { deletes(manga, source, chapters, kept, provider) }
    }

    /** Before the user deletes all of [manga]'s downloads: its kept rows' files, and its hidden rows. */
    suspend fun keptDeletes(manga: Manga, source: Source, provider: DownloadProvider): KeptDeletes =
        guarded(KeptDeletes.NONE) {
            val records = store.of(SeriesKey.of(manga))
            if (records.isEmpty()) return@guarded KeptDeletes.NONE
            val kept = records.filterValues { it.hidden == null }
            val chapters = graph().chapterRepository.getChapterByMangaId(manga.id).filter { it.url in kept }
            deletes(manga, source, chapters, kept, provider, wholeSeries = true)
        }

    private suspend fun deletes(
        manga: Manga,
        source: Source,
        chapters: List<Chapter>,
        kept: Map<String, KeptRow>,
        provider: DownloadProvider,
        wholeSeries: Boolean = false,
    ): KeptDeletes {
        val seriesDir = provider.findMangaDir(manga.title, source)
        val folder = seriesDir?.let { SeriesFolder.of(it) }
        val files = folder?.keptFiles(manga, graph().chapterRepository.getChapterByMangaId(manga.id), kept)
        fun fileOf(chapter: Chapter) = files?.fileOf(chapter)?.let(folder::find)
        return KeptDeletes(
            dirs = seriesDir to chapters.flatMap { files?.filesOf(it).orEmpty() }
                .flatMap { folder?.all(it.withoutCbz).orEmpty() }.distinctBy { it.uri },
            kept = chapters.filter { it.url in kept && it.mangaId == manga.id }.associateWith(::fileOf),
            sameNamed = folder?.let { chapters.flatMap(provider::validNames).mapNotNull(it::find) }.orEmpty()
                .distinctBy { it.uri },
            seriesDir = seriesDir,
            // Without a folder a marked chapter has no download only if the storage could be read
            missingIsGone = (seriesDir == null || folder != null) && downloadsRootReadable(),
            wholeSeries = wholeSeries,
        )
    }

    internal fun downloadsRootReadable(): Boolean {
        val root = DownloadLocation.root(graph().storageManager) ?: return false
        return root.exists() && root.canRead() && root.listed() != null
    }

    /**
     * The user deleted downloads: the kept chapters in [deletes] whose file is now gone, or that had none while the
     * storage could be read, have nothing left to show, so their rows and records go too, and with all of the series'
     * downloads gone the hidden rows' records as well. A file that is still there (a failed delete) keeps its row and
     * goes back into the download cache through [restore], so the row still shows as downloaded, as do other chapters'
     * files of the same name. A row whose file moved hands its history to the chapter it [became] (row id to chapter,
     * of any series) as it goes.
     */
    suspend fun onDownloadsDeleted(
        manga: Manga,
        deletes: KeptDeletes,
        restore: suspend (name: String, seriesDir: UniFile, manga: Manga) -> Unit,
        became: Map<Long, Chapter> = emptyMap(),
    ) {
        if (deletes.kept.isEmpty() && deletes.sameNamed.isEmpty() && !deletes.wholeSeries) return
        guarded(Unit) {
            val gone = deletes.kept.filter { (_, dir) -> if (dir == null) deletes.missingIsGone else !dir.exists() }
            deletes.seriesDir?.let { seriesDir ->
                ((deletes.kept - gone.keys).values.filterNotNull() + deletes.sameNamed)
                    .filter { it.exists() }
                    .distinctBy { it.uri }
                    .forEach { dir -> dir.name?.let { restore(it.withoutCbz, seriesDir, manga) } }
            }
            val seriesGone = deletes.wholeSeries &&
                if (deletes.seriesDir == null) deletes.missingIsGone else !deletes.seriesDir.exists()
            // Where nothing can be read any more nothing is found either
            if ((gone.isEmpty() && !seriesGone) || !downloadsRootReadable()) return@guarded
            val urls = gone.keys.mapTo(HashSet()) { it.url }
            store.transaction {
                store.update(SeriesKey.of(manga)) { stored ->
                    stored.filter { (url, row) -> url !in urls && !(seriesGone && row.hidden != null) }
                }
                val carried = gone.keys.mapNotNull { row -> became[row.id]?.let { row.id to it } }.toMap()
                if (carried.isNotEmpty()) {
                    val history = (carried.values.map { it.mangaId } + manga.id).distinct()
                        .flatMap { graph().historyRepository.getHistoryByMangaId(it) }
                    carryHistory(carried.mapValues { it.value.id }, history, graph())
                }
                // The repository has no other call that deletes rows
                if (gone.isNotEmpty()) {
                    graph().chapterRepository.updateFromRemote(
                        removedIds = gone.keys.map { it.id },
                        added = emptyList(),
                        updated = emptyList(),
                    )
                }
            }
        }
    }

    /** How many of [manga]'s chapters are marked; a record without a row (restored from a backup) isn't one. */
    suspend fun markedCount(manga: Manga): Int = guarded(0) {
        val kept = keptNow(manga)
        if (kept.isEmpty()) return@guarded 0
        graph().chapterRepository.getChapterByMangaId(manga.id).count { it.url in kept }
    }

    /** The series page's "Delete downloaded chapters?", saying how many chapters leave the list with them. */
    suspend fun deleteDownloadsMessage(context: Context, manga: Manga?): String {
        val question = context.stringResource(MR.strings.delete_downloads_for_manga)
        val count = manga?.let { markedCount(it) } ?: 0
        if (count == 0) return question
        return "$question ${context.pluralStringResource(MR.plurals.neiro_not_on_source_leave, count, count)}"
    }

    /**
     * Deletes the downloads of [chapters], [manga]'s, by [delete], or calls [ask] first when some are marked: in [scope],
     * as that is read from the table. Whether it does, so without a series.
     */
    fun asks(
        scope: CoroutineScope,
        manga: Manga?,
        chapters: List<Chapter>,
        ask: (List<Chapter>) -> Unit,
        delete: (List<Chapter>) -> Unit,
    ): Boolean {
        manga ?: return false
        scope.launch {
            val kept = guarded(null) { keptNow(manga) }
            // Without an answer too: a kept one can't be downloaded again
            if (kept == null || chapters.any { it.url in kept }) ask(chapters) else delete(chapters)
        }
        return true
    }

    /** Whether deleting the Updates screen's [items] must ask first ([ask] is then called): some are marked. */
    suspend fun asks(items: List<UpdatesItem>, ask: (List<UpdatesItem>) -> Unit): Boolean {
        if (deleting(items).none { (_, marked) -> marked }) return false
        ask(items)
        return true
    }

    /** Of [chapters], the ones a delete acts on (marked or downloaded), each with whether it is marked. */
    fun <T> deleting(
        chapters: List<T>,
        isMarked: (T) -> Boolean,
        isDownloaded: (T) -> Boolean,
    ): List<Pair<T, Boolean>> = chapters.mapNotNull { chapter ->
        val marked = isMarked(chapter)
        if (marked || isDownloaded(chapter)) chapter to marked else null
    }

    /** As [deleting], for [manga]'s [chapters] with [marked] URLs, by the download cache. */
    fun deleting(manga: Manga, chapters: List<Chapter>, marked: Set<String>): List<Pair<Chapter, Boolean>> {
        val files = guarded(null) { graph().seriesFiles }
        return deleting(chapters, { it.url in marked }) { chapter ->
            files == null || files.isDownloaded(manga, chapter)
        }
    }

    /** As [deleting], for the Updates screen's [items]. */
    suspend fun deleting(items: List<UpdatesItem>): List<Pair<UpdatesItem, Boolean>> {
        val marked = guarded(emptySet()) {
            val getManga = graph().getManga
            items.groupBy { it.update.mangaId }.flatMapTo(HashSet()) { (mangaId, updates) ->
                val kept = getManga.await(mangaId)?.let { keptNow(it) }.orEmpty()
                updates.filter { it.update.chapterUrl in kept }
            }
        }
        return deleting(items, { it in marked }) { it.downloadStateProvider() == Download.State.DOWNLOADED }
    }

    internal inline fun <T> guarded(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e)
        fallback
    }
}
