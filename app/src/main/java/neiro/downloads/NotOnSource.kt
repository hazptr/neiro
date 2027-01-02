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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.bgm.ChapterAudioSupport
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.details.sourceTitle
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
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@ContributesTo(AppScope::class)
interface NotOnSourceGraph {
    val keptChapters: KeptChapters
    val chapterRepository: ChapterRepository
    val mangaRepository: MangaRepository
    val downloadManager: DownloadManager
    val seriesFiles: SeriesFiles
    val downloadProvider: DownloadProvider
    val getManga: GetManga
    val downloadLocation: DownloadLocation
    val downloadCache: DownloadCache
    val libraryPreferences: LibraryPreferences
    val sourceManager: SourceManager
    val historyRepository: HistoryRepository
    val folderListing: FolderListing
    val chapterFiles: ChapterFiles
}

/** What a delete the user asked for takes, and what becomes of its series' kept rows, worked out before it begins. */
class KeptDeletes internal constructor(
    internal val seriesDir: UniFile? = null,
    /**
     * The files of the chapters to delete, with all of the series of its kept rows; null when it couldn't be read which
     * file is whose, so none is deleted.
     */
    internal val files: Map<Chapter, List<UniFile>>? = emptyMap(),
    /** The kept ones of the chapters. */
    internal val kept: List<Chapter> = emptyList(),
    /** Whether a chapter without a file surely has no download: the storage could be read. */
    internal val missingIsGone: Boolean = false,
    /** All the series' downloads go, and with them the hidden rows. */
    internal val wholeSeries: Boolean = false,
) {
    /** As these, for the kept chapters [ids] alone: any other keeps its row, whatever became of its file. */
    internal fun only(ids: Set<Long>) =
        KeptDeletes(seriesDir, files, kept.filter { it.id in ids }, missingIsGone, wholeSeries)
}

/**
 * [SyncChaptersWithSource]'s removed chapters: all of them for Mihon's read and bookmark carry-over, but only
 * [deletedIds] leave the database. Chapters kept on an earlier refresh and still kept are left out entirely, so a
 * refresh that changes nothing else stays a no-op.
 */
class RemovedChapters(chapters: List<Chapter>, val deletedIds: List<Long>) : List<Chapter> by chapters

/**
 * One chapter refresh's kept rows, made by [NotOnSource.refresh] before Mihon's rename loop; [removed] takes Mihon's
 * removed chapters after it.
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
    private val local: Boolean = false,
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
     * A row kept before stays: only an index rebuild hides it. A row the source drops now stays when it has a download, by
     * the [DownloadIndex]. One whose exact chapter ([ChapterIdentity.pairs]) the source lists without a download
     * (re-uploaded under a new URL, or listed again after a migration brought the row) hands it over, and goes: a queued
     * download of that chapter is cancelled first, and the chapter takes the row's read state, bookmark, progress and
     * history (one listed before by [carry], one new to the list as it is inserted, [KeptRefresh.writing]). Every other
     * kept download takes the name only its own URL gives, so its name tells whose it is; a rename that can't happen now
     * (storage unreadable, name taken) is pending, and tried again on each refresh. An empty source list never gets here
     * (Mihon throws first), and a short one adds nothing to hand over to, so it can only keep rows, never move files. While
     * the downloads folder wasn't listed ([ChapterFiles.isListed]), no removed row leaves the database.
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
        val deferred = !graph.chapterFiles.isListed(manga)
        if (deferred) logcat(LogPriority.WARN) { "Downloads not indexed, removed chapters wait: ${manga.title}" }
        val rows = dbChapters.associateBy { it.url }
        val names = graph.downloadCache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty()
        if (!deferred) dividing(manga, names, removed, graph)
        val filesOf = graph.chapterFiles.filesOf(manga, names)
        val downloaded = removed.filterTo(HashSet()) { filesOf(it).isNotEmpty() }

        // Any listed chapter without a download takes its exact match, so a chapter listed again merges
        val exact = ChapterIdentity.pairs(removed.filter { it in downloaded }, listed)
            .filterValues { filesOf(it).isEmpty() }
        // And one just dropped the only one its file is called like: its address has changed with more
        val byName = listed.filter { it !in exact.values && filesOf(it).isEmpty() }
            .flatMap { new -> provider.validNames(new).toSet().map { it to new } }
            .groupBy({ it.first }, { it.second })
        val pairs = exact + removed.filter { it in downloaded && it !in exact && it.url !in previous }
            .mapNotNull { old -> byName[filesOf(old).first()]?.singleOrNull()?.let { old to it } }
            .filter { (old, new) -> old.chapterNumber == new.chapterNumber }
        val renamed = HashSet<Chapter>()
        val merged = HashMap<String, Chapter>()
        pairs.forEach { (old, new) ->
            val listedRow = rows[new.url]
            // Its download would be a second one
            listedRow?.let { graph.downloadManager.getQueuedDownloadOrNull(it.id) }
                ?.let { graph.downloadManager.cancelQueuedDownloads(listOf(it)) }
            if (!guarded(false) { graph.downloadManager.renameChapter(source, manga, old, new) }) return@forEach
            renamed += old
            if (listedRow != null) guarded(Unit) { carry(manga, old, listedRow, graph) } else merged[new.url] = old
        }

        // Files in another folder, as after a source migrator, are the chapters' that are listed now, too
        val elsewhere = ChapterIdentity.pairs(removed.filter { it !in downloaded && !deferred }, listed)
        provider.neiroIndex
            .chaptersMoved(SeriesKey.of(manga), elsewhere.entries.associate { (old, new) -> old.url to new.url })

        val kept = HashMap<Chapter, KeptRow>()
        removed.filter { it !in renamed && (it.url in previous || it in downloaded) }.forEach { chapter ->
            val record = previous[chapter.url]
            // Kept before but not in the index: as it was, until an index rebuild
            val pending = if (chapter !in downloaded) {
                record?.pending == true
            } else {
                !guarded(false) {
                    DownloadFolders.series(provider, source, manga.sourceTitle) {
                        graph.seriesFiles.rename(manga, source, chapter, chapter, isOwn = true)
                    }
                }
            }
            // A file under a name not its own ([KeptRow.file]) has its own name once renamed
            kept[chapter] = (record ?: KeptRow()).copy(
                pending = pending,
                file = record?.file?.takeIf { chapter !in downloaded || pending },
            )
        }
        return KeptRefresh(
            manga,
            dbChapters,
            listed,
            stored,
            kept,
            previous.keys,
            deferred = deferred,
            merged = merged,
        )
    }

    /**
     * Gives each unclear file whose chapters all are in [removed], what [manga]'s source drops now, to one of them, one with
     * marks if there is, with the state of those of the same number: else none of them would have a file, and all their
     * marks would go.
     */
    private suspend fun dividing(manga: Manga, names: Set<String>, removed: List<Chapter>, graph: NotOnSourceGraph) {
        val files = graph.chapterFiles.look(manga, names)
        val stored = names.mapTo(HashSet()) { it.lowercase() }
        val own = setOf(SeriesKey.of(manga))
        files.all.filter { it.isUnclear && it.series == own && it.name.lowercase() in stored }.forEach { file ->
            val chapters = graph.chapterFiles.near(manga, file.name)
            val rows = removed.filter { manga.address(it) in chapters }
            if (rows.isEmpty() || rows.size < chapters.size) return@forEach
            val without = rows.filter { files.of(manga.address(it), names).isEmpty() }
            val onto = without.firstOrNull { it.read || it.bookmark || it.lastPageRead > 0 }
                ?: without.firstOrNull() ?: rows.first()
            graph.chapterFiles.give(manga, file.name, onto, Known.NAME)
            val ofNumber = (without - onto).filter {
                onto.isRecognizedNumber && it.chapterNumber == onto.chapterNumber &&
                    ChapterIdentity.sameVolume(it, onto)
            }
            ofNumber.forEach { carry(manga, it, onto, graph) }
        }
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

    /**
     * Called once the download index has been rebuilt from the storage, the one place kept rows are compared with it:
     * a kept row whose file the index doesn't have leaves its chapter list, its record kept hidden (read, bookmark,
     * progress), and a hidden row whose file the index has comes back as it was. Titles whose series folder the index
     * doesn't have (storage unreadable, sources not loaded yet, a title whose folder has another name) are left alone,
     * and so are titles whose folder something works in now ([ifIdle]: a match or migration renaming its files, a
     * recovery, a download finishing): the index may have listed it half way, and the next rebuild looks again. Each
     * title's records and rows are read under its folder lock, after any such work ended.
     */
    suspend fun onIndexRebuilt(cache: DownloadCache, scope: CoroutineScope, changed: () -> Unit) = guarded(Unit) {
        val graph = graph()
        graph.chapterFiles.onRebuilt()
        // Apart, as nothing is to wait for it; each folder something works with is looked at then
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            guarded(Unit) { if (graph.chapterFiles.lookAtAll()) changed() }
        }
        graph.keptChapters.all().keys.forEach { title ->
            guarded(Unit) {
                // Records go with their title (the table's triggers), so one without it is a restore still running
                val manga = graph.mangaRepository.getMangaByUrlAndSourceId(title.url, title.source) ?: return@guarded
                val idle = ifIdle(manga) {
                    val records = graph.keptChapters.of(title)
                    val chapters = graph.chapterRepository.getChapterByMangaId(manga.id)
                    reconcile(manga, records, chapters, cache.chapterDirNames(manga.sourceTitle, manga.source), graph)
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
     * Each shown record with a row is decided by whether that row has a file: without one the row goes and the record is
     * hidden, in one transaction. A hidden record without a row comes back when the index has a file for it; the row and
     * the shown record are written together. A shown record without a row (restored from a backup whose chapters didn't
     * have it) is left as it is; counts skip it ([markedCount]).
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
        val filesOf = graph.chapterFiles.filesOf(manga, names)
        val gone = chapters.filter { it.url in records && filesOf(it).isEmpty() }
        val returning = records.filterKeys {
            it !in urls
        }.mapNotNull { (url, row) -> row.hidden?.chapter(manga.id, url) }
            .filter { filesOf(it).isNotEmpty() }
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

    /** A marked [chapter]'s download. */
    internal suspend fun download(manga: Manga, source: Source, chapter: Chapter): UniFile? {
        val dir = graph().downloadProvider.findMangaDir(manga.sourceTitle, source) ?: return null
        return graph().chapterFiles.find(manga, listOf(chapter), dir)?.get(chapter)?.first()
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

    /** Before the user deletes the downloads of [chapters], or with null all of [manga]'s. */
    suspend fun deletes(manga: Manga, source: Source, chapters: List<Chapter>?): KeptDeletes {
        if (chapters?.isEmpty() == true) return KeptDeletes()
        return guarded(KeptDeletes(files = null)) {
            val graph = graph()
            val kept = keptNow(manga)
            val dir = graph.downloadProvider.findMangaDir(manga.sourceTitle, source)
            val all = chapters ?: graph.chapterRepository.getChapterByMangaId(manga.id).filter { it.url in kept }
            val files = if (dir == null || all.isEmpty()) emptyMap() else graph.chapterFiles.find(manga, all, dir)
            val marked = all.filter { it.url in kept && it.mangaId == manga.id }
            KeptDeletes(
                seriesDir = dir,
                files = files,
                kept = marked,
                // Without a folder a marked chapter has no download only if the storage could be read
                missingIsGone = (marked.isNotEmpty() || dir == null) && files != null && downloadsRootReadable(),
                wholeSeries = chapters == null,
            )
        }
    }

    internal fun downloadsRootReadable(): Boolean {
        val root = graph().downloadLocation.root() ?: return false
        return root.exists() && root.canRead() && root.listed() != null
    }

    /**
     * The user deleted downloads: the kept chapters in [deletes] whose file is now gone, or that had none while the
     * storage could be read, have nothing left to show, so their rows and records go too, and with all of the series'
     * downloads gone the hidden rows' records as well. One with a file still there (a failed delete) keeps its row. A row
     * whose file moved hands its history to the chapter it [became] (row id to chapter, of any series) as it goes.
     */
    suspend fun onDownloadsDeleted(manga: Manga, deletes: KeptDeletes, became: Map<Long, Chapter> = emptyMap()) {
        if (deletes.kept.isEmpty() && !deletes.wholeSeries) return
        guarded(Unit) {
            val gone = deletes.kept.filter { row ->
                val files = deletes.files?.get(row).orEmpty()
                if (files.isEmpty()) deletes.missingIsGone else files.none { it.exists() }
            }
            val seriesGone = deletes.wholeSeries &&
                if (deletes.seriesDir == null) deletes.missingIsGone else !deletes.seriesDir.exists()
            // Where nothing can be read any more nothing is found either
            if ((gone.isEmpty() && !seriesGone) || !downloadsRootReadable()) return@guarded
            val urls = gone.mapTo(HashSet()) { it.url }
            store.transaction {
                store.update(SeriesKey.of(manga)) { stored ->
                    stored.filter { (url, row) -> url !in urls && !(seriesGone && row.hidden != null) }
                }
                val carried = gone.mapNotNull { row -> became[row.id]?.let { row.id to it } }.toMap()
                if (carried.isNotEmpty()) {
                    val history = (carried.values.map { it.mangaId } + manga.id).distinct()
                        .flatMap { graph().historyRepository.getHistoryByMangaId(it) }
                    carryHistory(carried.mapValues { it.value.id }, history, graph())
                }
                // The repository has no other call that deletes rows
                if (gone.isNotEmpty()) {
                    val _ = graph().chapterRepository.updateFromRemote(
                        removedIds = gone.map { it.id },
                        added = emptyList(),
                        updated = emptyList(),
                    )
                }
            }
        }
    }

    /**
     * After a move of [manga]'s downloads: each kept row ([keptGoing]) whose download is where it should be goes, its
     * history to the chapter it [became], and so does one whose file is gone for good ([Outcome.GONE]). Every other one
     * stays, with its read state and history, whatever its file is called now: a download left in flight goes back to
     * it at a later recovery, and one whose new chapter isn't there yet has nothing to hand them to.
     */
    internal suspend fun onDownloadsMoved(
        manga: Manga,
        keptGoing: KeptDeletes,
        outcomes: Map<Long, Outcome?>,
        became: Map<Long, Chapter>,
    ) {
        val left = outcomes.filter { (id, outcome) ->
            outcome == Outcome.GONE || (outcome == Outcome.PLACED && id in became)
        }.keys
        onDownloadsDeleted(manga, keptGoing.only(left), became)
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
}
