package neiro.migration

import android.content.Context
import android.widget.Toast
import com.hippo.unifile.UniFile
import dev.icerock.moko.resources.PluralsResource
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.downloads.KeptFiles
import neiro.downloads.NotOnSource
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import kotlin.time.Clock

/** At most this many bytes of the old downloads are read to tell identical Local copies apart. */
private const val IDENTICAL_READ_LIMIT = 256L * 1024 * 1024

/** The moves for one migration: the rows going onto the new entry ([DownloadMove.targetDownloaded]: replacing). */
class DownloadMoves internal constructor(
    internal val current: Manga,
    internal val target: Manga,
    internal val currentSource: Source,
    internal val targetSource: Source,
    internal val moves: List<DownloadMove>,
    /** Copy the files instead of moving them; the old entry keeps its downloads. */
    internal val copy: Boolean,
    /** Migrate (the old entry leaves the library) rather than Copy. */
    internal val replace: Boolean,
)

/**
 * What [MoveDownloadsToTarget.review] decided for one migration: the [moves] onto the new entry (null: none), and
 * what happens to the old entry's downloads that don't move ([notMoved]; [toDelete]: the listed downloads a Delete
 * removes; [toLocal]: the listed downloads To Local moves; [local]: what Local keeps for names it already has, with
 * [localVerify]: the names on Keep Local only because the copies were identical, checked again before one is dropped).
 * [current] and [target] are the entries as stored before the migration changed them.
 */
class ReviewedDownloads internal constructor(
    internal val current: Manga?,
    internal val target: Manga?,
    internal val currentSource: Source?,
    internal val moves: DownloadMoves?,
    internal val notMoved: NotMovedAction,
    internal val toDelete: List<Chapter>,
    internal val toLocal: List<Chapter>,
    internal val local: Map<String, LocalChoice>,
    /** Migrate (the old entry leaves the library) rather than Copy. */
    internal val replace: Boolean = false,
    internal val localVerify: Set<String> = emptySet(),
    /** The old entry's download folder is the new entry's too: a move leaves the files where they are. */
    internal val shared: Boolean = false,
) {
    /** Counts for the closing message, in chapters. */
    internal val counts = DownloadCounts(copy = moves?.copy == true)

    /** To Local got to its file work ([MoveDownloadsToLocal]); until then its downloads count as failed. */
    @Volatile internal var localRan = false

    /** Downloads To Local was to move that it never got to (the migration ended first): they stay, as failed. */
    internal val toLocalNotRun: Int
        get() = if (notMoved == NotMovedAction.TO_LOCAL && !localRan) toLocal.size else 0

    /** Some file work follows the review. */
    internal val hasWork: Boolean
        get() = moves != null || toDelete.isNotEmpty() || toLocal.isNotEmpty()

    /**
     * Mihon's delete of the whole old download folder never runs: it would take files the review never listed. A
     * Delete removes only [toDelete], in [MoveDownloadsToTarget.invoke]. Kept so Mihon's delete line stays one line.
     */
    val deleteOld: Boolean
        get() = false

    internal companion object {
        /** Nothing happens to the downloads. */
        val NONE = ReviewedDownloads(
            current = null,
            target = null,
            currentSource = null,
            moves = null,
            notMoved = NotMovedAction.KEEP,
            toDelete = emptyList(),
            toLocal = emptyList(),
            local = emptyMap(),
        )
    }
}

/**
 * What the file work did, in chapters: onto the new entry ([placed]; [placedInPlace]: moved in a folder both entries
 * share, not said; [replaced]: of those, the ones in place of the copy there), into Local, dropped for Local's identical
 * copy ([inLocal]), deleted (also for Local's own copy kept by choice), chosen moves and deletes that didn't go
 * through ([failed]), downloads left with the old entry because Local took their name since the review ([localTaken]),
 * and not-moved downloads kept because a move holds their files ([kept]).
 */
internal class DownloadCounts(val copy: Boolean) {
    @Volatile var placed = 0

    @Volatile var placedInPlace = 0

    @Volatile var replaced = 0

    @Volatile var inLocal = 0

    @Volatile var toLocal = 0

    @Volatile var deleted = 0

    @Volatile var failed = 0

    @Volatile var localTaken = 0

    @Volatile var kept = 0

    /** Everything counted so far. */
    val settled: Int
        get() = placed + placedInPlace + toLocal + inLocal + deleted + failed + localTaken + kept

    operator fun plusAssign(other: DownloadCounts) {
        placed += other.placed
        placedInPlace += other.placedInPlace
        replaced += other.replaced
        inLocal += other.inLocal
        toLocal += other.toLocal
        deleted += other.deleted
        failed += other.failed
        localTaken += other.localTaken
        kept += other.kept
    }
}

/**
 * The closing message for [counts] ("3 downloads moved · 1 to Local · 2 deleted · 1 failed"), only the parts that
 * aren't zero; null when nothing happened.
 */
internal fun downloadsMessage(context: Context, counts: DownloadCounts): String? {
    fun part(plural: PluralsResource, count: Int) =
        count.takeIf { it > 0 }?.let { context.pluralStringResource(plural, it, it) }
    val placed = if (counts.copy) {
        MR.plurals.neiro_migration_downloads_copied
    } else {
        MR.plurals.neiro_migration_downloads_moved
    }
    val parts = listOfNotNull(
        part(placed, counts.placed),
        part(MR.plurals.neiro_migration_downloads_replaced, counts.replaced),
        part(MR.plurals.neiro_migration_downloads_to_local, counts.toLocal),
        part(MR.plurals.neiro_migration_downloads_in_local, counts.inLocal),
        part(MR.plurals.neiro_migration_downloads_deleted, counts.deleted),
        part(MR.plurals.neiro_migration_downloads_failed, counts.failed),
        part(MR.plurals.neiro_migration_downloads_kept, counts.kept),
        part(MR.plurals.neiro_migration_local_taken, counts.localTaken),
    )
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/**
 * One message per migration, or per bulk run: what happened to the downloads, said when the migration's (or the
 * run's) coroutine has ended, however it ended, so a later step failing or a cancel can't swallow it.
 */
internal class DownloadsAnnouncer(private val context: Context, private val scope: CoroutineScope) {

    /** Adds [reviewed]'s counts to what the current migration, or its bulk run, says when it ends. */
    suspend fun register(reviewed: ReviewedDownloads) {
        val coroutineContext = currentCoroutineContext()
        val job = coroutineContext[Job]
        val run = coroutineContext[MigrationRun]
        val summary = run?.summary ?: Summary()
        val first = summary.add(reviewed)
        if (!first) return
        val owner = when {
            job == null -> null
            run != null -> runJob(job, run)
            else -> job
        }
        if (owner == null) {
            say(summary)
            return
        }
        owner.invokeOnCompletion { say(summary) }
    }

    private fun say(summary: Summary) {
        val message = downloadsMessage(context, summary.total()) ?: return
        scope.launch(Dispatchers.Main) { context.toast(message, Toast.LENGTH_LONG) }
    }

    /** The outermost coroutine of the bulk run [run] that [job] belongs to: it ends with the run. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun runJob(job: Job, run: MigrationRun): Job {
        var current = job
        while (true) {
            val parent = current.parent
            if (parent !is CoroutineScope || parent.coroutineContext[MigrationRun] !== run) return current
            current = parent
        }
    }

    /** The migrations one message covers. */
    class Summary {
        private val reviewed = mutableListOf<ReviewedDownloads>()

        /** True for the first one. */
        @Synchronized
        fun add(item: ReviewedDownloads): Boolean {
            reviewed += item
            return reviewed.size == 1
        }

        @Synchronized
        fun total(): DownloadCounts {
            val total = DownloadCounts(copy = reviewed.any { it.counts.copy })
            reviewed.forEach {
                total += it.counts
                total.failed += it.toLocalNotRun
            }
            return total
        }
    }
}

/**
 * Takes the old entry's downloads along when the user chose to ([MigrateDownloadsPreferences.downloads]): Migrate
 * moves them onto the new entry's matching chapters, Copy copies them. [review] plans every download before the
 * migration changes anything, asking when something needs a decision; [invoke] does the file work. Never replaces a
 * download unless the user chose that, and then only once the incoming copy is in place.
 */
@Inject
class MoveDownloadsToTarget(
    private val context: Context,
    private val preferences: MigrateDownloadsPreferences,
    private val uploadsPreferences: ChapterUploadsPreferences,
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val downloadManager: DownloadManager,
    private val storageManager: StorageManager,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val getManga: GetManga,
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId,
    private val updateManga: UpdateManga,
    private val requests: DownloadReviewRequests,
    private val files: DownloadFiles,
    private val sourceManager: SourceManager,
    private val networkToLocalManga: NetworkToLocalManga,
    private val updateMangaFromRemote: UpdateMangaFromRemote,
    @AppCoroutineScope scope: CoroutineScope,
) {

    private val announcer = DownloadsAnnouncer(context, scope)

    /**
     * The decisions for migrating [current] to [target] ([replace]: Migrate, else Copy), asking the user first when
     * any download has a problem. Throws [MigrationStopped] when the user stops a bulk run or cancels from the review,
     * and stops a migration of an entry to itself before anything changes ([refuseSameEntry]); never throws
     * otherwise. Call after the target's chapters are synced. Both entries are read again first: the sync may have
     * renamed the target, and its title names its download folder.
     */
    suspend fun review(
        current: Manga,
        target: Manga,
        replace: Boolean,
    ): ReviewedDownloads {
        if (current.id == target.id) refuseSameEntry(current)
        return reviewStored(
            current = getManga.await(current.id) ?: current,
            target = getManga.await(target.id) ?: target,
            replace = replace,
        )
    }

    /** [review] with [current] and [target] as stored now. */
    private suspend fun reviewStored(current: Manga, target: Manga, replace: Boolean): ReviewedDownloads {
        // An uninstalled extension's stub names the same download folder
        val currentSource = sourceManager.getOrStub(current.source)
        val targetSource = sourceManager.get(target.source)
        // Files an interrupted earlier run left in flight count as downloads again, whatever is planned now
        withContext(Dispatchers.IO) {
            try {
                files.recoverIfNeeded(
                    provider.findMangaDir(current.title, currentSource) to current,
                    targetSource?.let { provider.findMangaDir(target.title, it) } to target,
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to recover interrupted download moves of ${current.title}" }
            }
        }
        if (!preferences.downloads.get() || targetSource == null) return ReviewedDownloads.NONE
        if (downloadManager.getDownloadCount(current) == 0) return ReviewedDownloads.NONE

        val shared = sharesFolder(current, currentSource, target, targetSource)
        val copy = !replace
        val run = currentCoroutineContext()[MigrationRun]
        val review = try {
            withContext(Dispatchers.IO) { buildReview(current, target, currentSource, targetSource, copy, shared, run) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Failed to plan the download moves of ${current.title}" }
            null
        } ?: return ReviewedDownloads.NONE

        val asked = needsReview(review.plan, review.options)
        val state = if (!asked) {
            ReviewState.of(review.plan, review.options, NotMovedAction.KEEP)
        } else {
            when (val result = requests.ask(review)) {
                is ReviewResult.Confirm -> result.state.also { state ->
                    run?.allowAnyGroup = state.options.allowAnyGroup
                    run?.groupMapping = state.options.groupMapping
                    // Only a choice the screen showed carries on (a shared folder's offers no Delete); Delete is never
                    // the start of a later migration
                    if (!copy && !shared && result.choiceShown) {
                        run?.notMoved = state.notMoved
                        if (state.notMoved != NotMovedAction.DELETE) preferences.notMoved.set(state.notMoved)
                    }
                }
                ReviewResult.Stop -> throw MigrationStopped()
                ReviewResult.Cancel -> {
                    currentCoroutineContext()[MigrateDialogRun]?.cancelled()
                    throw MigrationStopped()
                }
            }
        }
        val decisions = state.decide(review)
        return ReviewedDownloads(
            current = current,
            target = target,
            currentSource = currentSource,
            moves = decisions.moves.takeIf { it.isNotEmpty() }?.let {
                DownloadMoves(current, target, currentSource, targetSource, it, copy, replace)
            },
            notMoved = decisions.notMoved,
            toDelete = chaptersToDelete(decisions, shared),
            toLocal = chaptersToLocal(decisions),
            local = decisions.local,
            replace = replace,
            localVerify = decisions.localVerify,
            shared = shared,
        )
    }

    /**
     * Says why a migration of [current] to itself doesn't run, then stops it before anything changes: a single
     * migration goes back to its screen, a bulk run skips the entry (Mihon's catch takes the exception) and goes on.
     */
    private suspend fun refuseSameEntry(current: Manga): Nothing {
        logcat(LogPriority.WARN) { "Not migrating ${current.title} to itself" }
        withContext(Dispatchers.Main) {
            context.toast(context.stringResource(MR.strings.neiro_migration_same_entry, current.title))
        }
        if (currentCoroutineContext()[MigrationRun] != null) throw IllegalStateException("Migration to the same entry")
        currentCoroutineContext()[MigrateDialogRun]?.cancelled()
        throw MigrationStopped()
    }

    private fun sharesFolder(current: Manga, currentSource: Source, target: Manga, targetSource: Source) =
        provider.getSourceDirName(currentSource).equals(provider.getSourceDirName(targetSource), ignoreCase = true) &&
            provider.getMangaDirName(current.title).equals(provider.getMangaDirName(target.title), ignoreCase = true)

    private suspend fun buildReview(
        current: Manga,
        target: Manga,
        currentSource: Source,
        targetSource: Source,
        copy: Boolean,
        shared: Boolean,
        run: MigrationRun?,
    ): DownloadReview? {
        val oldChapters = getChaptersByMangaId.await(current.id)
        val downloadedIds = downloadManager.getDownloadedChapterIds(oldChapters, current)
        val old = oldChapters.filter { it.id in downloadedIds }.sortedBy { it.sourceOrder }
        if (old.isEmpty()) return null
        val targets = getChaptersByMangaId.await(target.id).sortedBy { it.sourceOrder }
        val oldDir = provider.findMangaDir(current.title, currentSource)
        val oldNames = oldDir?.let { files.names(it) }.orEmpty()
        val owners = provider.fileOwners(oldChapters)
        val kept = NotOnSource.files(current, oldChapters, oldNames)
        val targetDownloaded = downloadManager.getDownloadedChapterIds(targets, target).let { downloaded ->
            if (!shared) return@let downloaded
            // In a shared folder, a file the old chapters use is theirs, not a download of the new entry
            val oldUsed = old.flatMapTo(HashSet()) { provider.chapterFileNames(it) }
            downloaded.filterTo(HashSet()) { id ->
                val chapter = targets.firstOrNull { it.id == id } ?: return@filterTo true
                provider.chapterFileNames(chapter).any { it in oldNames && it !in oldUsed }
            }
        }
        val options = MatchOptions(
            allowAnyGroup = run?.allowAnyGroup ?: false,
            groupMapping = run?.groupMapping.orEmpty(),
            preferredGroups = uploadsPreferences.effectiveOrder(target),
        )
        val (localClashes, localIdentical) = if (copy || oldDir == null) {
            LocalClashes()
        } else {
            localClashes(old, owners, oldDir, oldNames)
        }
        // Two sources of one name are told apart by their language
        val sameName = currentSource.name == targetSource.name
        return DownloadReview(
            title = current.title,
            oldSourceName = if (sameName) currentSource.toString() else currentSource.name,
            targetSourceName = if (sameName) targetSource.toString() else targetSource.name,
            oldChapters = old,
            targets = targets,
            targetDownloaded = targetDownloaded,
            options = options,
            plan = DownloadMatcher.plan(old, targets, targetDownloaded, options),
            notMoved = startingNotMoved(run?.notMoved, preferences.notMoved.get()),
            copy = copy,
            position = run?.position(current.id),
            localClashes = localClashes,
            localIdentical = localIdentical,
            fileNames = old.associate {
                it.id to kept.files(it, provider.chapterNames(it, oldNames, owners)) { name -> name }
            },
            chapterCounts = if (sameName && currentSource.toString() == targetSource.toString()) {
                oldChapters.size to targets.size
            } else {
                null
            },
            sizes = if (copy && oldDir != null) {
                { withContext(Dispatchers.IO) { sizes(old, oldDir, kept) } }
            } else {
                null
            },
            sides = { row, local ->
                withContext(Dispatchers.IO) {
                    try {
                        sides(row, local, current, target, currentSource, targetSource, localClashes)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        logcat(LogPriority.WARN, e) { "Couldn't find both copies of ${row.old.name}" }
                        null
                    }
                }
            },
            shared = shared,
        )
    }

    /**
     * [names]: old chapter id to its file name, for the downloads whose name the Local folder they would go to already
     * has; [identical]: finds those whose Local copy holds the same bytes.
     */
    private data class LocalClashes(
        val names: Map<Long, String> = emptyMap(),
        val identical: suspend () -> Set<Long> = { emptySet() },
    )

    /** The downloads of [old] that clash in Local ([LocalClashes]); [owners]: [fileOwners]; [oldNames] lists [oldDir]. */
    private fun localClashes(
        old: List<Chapter>,
        owners: Map<String, Set<Long>>,
        oldDir: UniFile,
        oldNames: List<String>,
    ): LocalClashes {
        val dirName = oldDir.name ?: return LocalClashes()
        val localDir = storageManager.getLocalSourceDirectory()?.findFile(dirName)?.takeIf { it.isDirectory }
            ?: return LocalClashes()
        val localNames = files.names(localDir).orEmpty().mapTo(HashSet()) { it.lowercase() }
        val names = old.mapNotNull { chapter ->
            provider.chapterNames(chapter, oldNames, owners).firstOrNull()?.takeIf {
                it.lowercase() in localNames
            }?.let { chapter.id to it }
        }.toMap()
        if (names.isEmpty()) return LocalClashes()
        return LocalClashes(names) {
            withContext(Dispatchers.IO) {
                try {
                    identicalInLocal(names, oldDir, localDir)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    logcat(LogPriority.WARN, e) { "Couldn't compare downloads with Local" }
                    emptySet()
                }
            }
        }
    }

    /** Which of [names] (old chapter id to file name) hold the same bytes in [oldDir] and [localDir]; sizes first. */
    private suspend fun identicalInLocal(names: Map<Long, String>, oldDir: UniFile, localDir: UniFile): Set<Long> {
        val localSizes = files.sizes(localDir).mapKeys { it.key.lowercase() }
        val candidates = identicalCandidates(names, files.sizes(oldDir), localSizes, IDENTICAL_READ_LIMIT)
        if (candidates.isEmpty()) return emptySet()
        val oldFiles = oldDir.listFiles().orEmpty().associateBy { it.name }
        val localFiles = localDir.listFiles().orEmpty().associateBy { it.name.orEmpty().lowercase() }
        return candidates.filterTo(HashSet()) { id ->
            val name = names.getValue(id)
            val incoming = oldFiles[name] ?: return@filterTo false
            val existing = localFiles[name.lowercase()] ?: return@filterTo false
            files.identical(incoming, existing)
        }
    }

    /**
     * Both copies of [row]: the old download, and the new entry's ([local]: Local's) copy it would replace; for Local,
     * also the name Keep both would give the incoming one.
     */
    private suspend fun sides(
        row: ReviewRow,
        local: Boolean,
        current: Manga,
        target: Manga,
        currentSource: Source,
        targetSource: Source,
        localClashes: Map<Long, String>,
    ): CompareSides {
        val oldDir = provider.findMangaDir(current.title, currentSource)
        val oldFile = oldDir?.let { dir ->
            val listed = dir.listFiles().orEmpty().toList()
            val chapters = getChaptersByMangaId.await(current.id)
            val found = provider.chapterFiles(row.old, listed, provider.fileOwners(chapters))
            NotOnSource.files(current, chapters, listed.mapNotNull { it.name }).files(row.old, found) { it.name }
                .firstOrNull()
        }
        val incoming = oldFile?.let { ChapterCopy(it) { current.id to row.old.id } }
        if (local) {
            val dirName = oldDir?.name
            val name = localClashes[row.old.id]
            val localDir = dirName?.let { storageManager.getLocalSourceDirectory()?.findFile(it) }
            val file = localDir?.listFiles()?.firstOrNull { it.name.equals(name, ignoreCase = true) }
            // The Local entry is named after the Local folder, whose case may differ from the old one's
            val localName = localDir?.name
            val existing = file?.let {
                val fileName = it.name
                ChapterCopy(it) {
                    if (fileName != null && localName != null) openLocal(localName, fileName, current.title) else null
                }
            }
            val keepBothName = if (localDir != null && name != null) {
                files.freeName(localDir, oldDir, fileName = name)
            } else {
                null
            }
            return CompareSides(incoming, existing, keepBothName)
        }
        val chapter = row.target
        val targetDir = provider.findMangaDir(target.title, targetSource)
        val file = if (chapter != null && targetDir != null) {
            provider.chapterFiles(
                chapter,
                targetDir.listFiles().orEmpty().toList(),
                provider.fileOwners(getChaptersByMangaId.await(target.id)),
            )
                .firstOrNull { it.uri != oldFile?.uri }
        } else {
            null
        }
        return CompareSides(incoming, file?.let { ChapterCopy(it) { chapter?.let { c -> target.id to c.id } } }, null)
    }

    /**
     * The Local entry and chapter for [fileName] in the Local folder [dirName], to open it in the reader: the entry
     * is added (outside the library) and its chapters read, as browsing Local does, when they aren't known yet.
     */
    private suspend fun openLocal(dirName: String, fileName: String, title: String): Pair<Long, Long>? =
        withContext(Dispatchers.IO) {
            val manga = getMangaByUrlAndSourceId.await(dirName, LocalSource.ID)
                ?: networkToLocalManga(Manga.create().copy(source = LocalSource.ID, url = dirName, title = title))
            suspend fun chapter() = getChaptersByMangaId.await(manga.id).firstOrNull { it.url == "$dirName/$fileName" }
            val chapter = chapter() ?: run {
                updateMangaFromRemote(manga, updateChapters = true)
                    .onFailure { logcat(LogPriority.WARN, it) { "Couldn't read the Local entry $dirName" } }
                chapter()
            }
            chapter?.let { manga.id to it.id }
        }

    /**
     * Does the file work for [reviewed]'s moves and deletes, then puts the new entry in the library (and, migrating,
     * takes the old one out) as the migration does next, so a cancel after the files changed never leaves them with an
     * entry outside the library. Waiting for other file work can be cancelled; once the file work starts, it and the
     * library update finish. Never throws otherwise. What happened is said once the migration (or its bulk run) ends.
     */
    suspend operator fun invoke(reviewed: ReviewedDownloads) {
        if (!reviewed.hasWork) return
        announcer.register(reviewed)
        val moves = reviewed.moves
        if (moves == null && reviewed.toDelete.isEmpty()) return
        val counts = reviewed.counts
        withContext(Dispatchers.IO) {
            val progress = MoveProgress()
            var started = false
            try {
                files.withFileLock {
                    started = true
                    var deleteTried = false
                    try {
                        // Its own step: a move that throws never keeps the deletes from running
                        try {
                            moves?.let { move(it, progress) }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            logcat(LogPriority.ERROR, e) { "Failed to move downloads of ${reviewed.current?.title}" }
                        } finally {
                            // Moved in a shared folder, the files stay where they were: nothing to say
                            if (reviewed.shared && moves?.copy != true) {
                                counts.placedInPlace = progress.placed
                            } else {
                                counts.placed = progress.placed
                            }
                            counts.placedInPlace += progress.inPlace
                            counts.replaced = progress.replaced
                            // A move that stopped part way leaves the rest with the old entry
                            counts.failed += progress.failed + (moves?.moves?.size ?: 0) - progress.done
                        }
                        deleteTried = true
                        try {
                            deleteNotMoved(reviewed)
                        } catch (e: Exception) {
                            logcat(LogPriority.ERROR, e) { "Failed to delete downloads of ${reviewed.current?.title}" }
                        }
                    } finally {
                        if (!deleteTried) counts.failed += reviewed.toDelete.size
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException && !started) {
                    // Never got to the files: nothing chosen happened
                    counts.failed += (moves?.moves?.size ?: 0) + reviewed.toDelete.size
                    throw e
                }
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to move downloads of ${reviewed.current?.title}" }
            }
            if (!started) return@withContext
            val current = reviewed.current ?: return@withContext
            val target = reviewed.target ?: return@withContext
            withContext(NonCancellable) {
                try {
                    updateManga.awaitAll(
                        listOfNotNull(
                            MangaUpdate(current.id) { favoriteAt = null }.takeIf { reviewed.replace },
                            MangaUpdate(target.id) {
                                favoriteAt = current.favoriteAt?.takeIf { reviewed.replace } ?: Clock.System.now()
                            },
                        ),
                    )
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to put ${target.title} in the library" }
                }
            }
        }
    }

    /**
     * Deletes the files of [reviewed]'s listed downloads that don't move ([ReviewedDownloads.toDelete]), nothing else
     * in the folder and never a file a planned move's old chapter also names, then the folder if that left it empty.
     * Counts every chapter once: deleted (also one whose files an earlier listed one took and deleted), failed (also
     * any it never got to), or kept (a move holds its files, or it has none left to delete).
     */
    private suspend fun deleteNotMoved(reviewed: ReviewedDownloads) {
        val chapters = reviewed.toDelete.takeIf { it.isNotEmpty() } ?: return
        val counts = reviewed.counts
        val gone = mutableListOf<Chapter>()
        // Chapters counted (deleted, failed or kept); the rest count as failed
        var counted = 0
        val current = reviewed.current
        try {
            current ?: return
            val source = reviewed.currentSource ?: return
            val dir = provider.findMangaDir(current.title, source) ?: run {
                // No folder: no files left to delete
                counts.kept += chapters.size
                counted = chapters.size
                return
            }
            val ids = chapters.mapTo(HashSet()) { it.id }
            downloadManager.getQueuedDownloadsByChapterId()
                .filterKeys { it in ids }
                .values.toList()
                .takeIf { it.isNotEmpty() }
                ?.let { downloadManager.cancelQueuedDownloads(it) }

            files.recover(dir to current)
            val listed = dir.listFiles().orEmpty().filter {
                val name = it.name.orEmpty()
                !name.startsWith('.') && !name.endsWith(Downloader.TMP_DIR_SUFFIX)
            }
            val rows = getChaptersByMangaId.await(current.id)
            val owners = provider.fileOwners(rows)
            val planned = reviewed.moves?.moves.orEmpty().map { it.old }
            // Chapter id to whether all its files went
            val outcome = HashMap<Long, Boolean>()
            var partly = false
            val kept = NotOnSource.files(current, rows, listed.mapNotNull { it.name })
            val entries = notMovedFiles(
                chapters,
                planned,
                { kept.files(it, provider.chapterFiles(it, listed, owners)) { file -> file.name } },
                { it.uri },
            )
            entries.forEach { entry ->
                val chapter = entry.chapter
                when {
                    entry.files.isNotEmpty() -> {
                        // Every file is tried, so one that can't go doesn't keep the others
                        val deleted = entry.files.map { files.delete(it, dir) }
                        outcome[chapter.id] = deleted.all { it }
                        if (deleted.all { it }) {
                            gone += chapter
                        } else {
                            partly = partly || deleted.any { it }
                            counts.failed++
                        }
                    }
                    entry.with != null -> when (outcome[entry.with.id]) {
                        true -> gone += chapter
                        else -> counts.failed++
                    }
                    // A move holds its files, or none are left
                    else -> counts.kept++
                }
                counted++
            }
            logcat { "Deleted ${gone.size} of ${chapters.size} not moved downloads of ${current.title}" }
            // A chapter with some of its files gone: the cache follows what is left on disk
            if (partly) files.refresh(dir to current)
            files.removeIfEmpty(current, source, dir)
        } finally {
            counts.deleted += gone.size
            counts.failed += chapters.size - counted
            if (gone.isNotEmpty() && current != null) downloadCache.removeChapters(gone, current)
        }
    }

    /**
     * How far [move] got: chosen downloads that got onto the new entry ([replaced]: in place of the copy there), that
     * are still with the old one, and how many of the moves it has been through ([done]).
     */
    private class MoveProgress {
        var placed = 0
        var inPlace = 0
        var replaced = 0
        var failed = 0
        var done = 0
    }

    private suspend fun move(plan: DownloadMoves, progress: MoveProgress) {
        val current = plan.current
        val target = plan.target
        // No folder: no files to move, nothing left to lose
        val oldDir = provider.findMangaDir(current.title, plan.currentSource) ?: run {
            progress.done = plan.moves.size
            return
        }
        val targetDir = provider.getMangaDir(target.title, plan.targetSource).getOrNull() ?: return

        // Nothing may write into either folder while files move
        val involved = plan.moves.flatMapTo(HashSet()) { listOfNotNull(it.old.id, it.target?.id) }
        downloadManager.getQueuedDownloadsByChapterId()
            .filterKeys { it in involved }
            .values.toList()
            .takeIf { it.isNotEmpty() }
            ?.let { downloadManager.cancelQueuedDownloads(it) }

        files.recover(oldDir to current, targetDir to target)
        val oldFiles = oldDir.listFiles().orEmpty().filter {
            val name = it.name.orEmpty()
            !name.startsWith('.') && !name.endsWith(Downloader.TMP_DIR_SUFFIX)
        }
        val oldRows = getChaptersByMangaId.await(current.id)
        val oldOwners = provider.fileOwners(oldRows)
        val targetOwners = provider.fileOwners(getChaptersByMangaId.await(target.id))
        val kept = NotOnSource.files(current, oldRows, oldFiles.mapNotNull { it.name })
        // Listed once: each new chapter takes at most one move, and a name taken since is refused when placing. A folder
        // shared with the old entry is listed again for each move, as its moves rename files the new chapters may name
        val shared = oldDir.uri == targetDir.uri
        val targetFiles = if (shared) emptyList() else targetDir.listFiles().orEmpty().toList()

        try {
            // Plain moves onto a free name go in one batch, a rename each; the rest, and any it didn't take, one by one
            val batched = if (plan.copy || shared) {
                emptyMap()
            } else {
                moveBatch(plan, oldDir, targetDir, oldFiles, oldOwners, kept, targetFiles, targetOwners, progress)
            }
            plan.moves.forEach { move ->
                if (move.old.id in batched) return@forEach
                val targetChapter = move.target
                // Gone since the review: nothing to move, nothing to lose
                val file = kept.files(move.old, provider.chapterFiles(move.old, oldFiles, oldOwners)) { it.name }
                    .firstOrNull()
                if (targetChapter != null && file != null) {
                    val listed = if (shared) targetDir.listFiles().orEmpty().toList() else targetFiles
                    val existing = provider.chapterFiles(targetChapter, listed, targetOwners)
                        // In a shared folder the old file can be the target's own copy
                        .filterNot { it.uri == file.uri }
                    if (plan.copy && oldDir.uri == targetDir.uri && file.name == finalName(targetChapter, file)) {
                        // A shared folder already holds it under the new entry's name: nothing to copy
                        progress.inPlace++
                    } else if (place(
                            plan,
                            move.old,
                            targetChapter,
                            file,
                            oldDir,
                            targetDir,
                            existing,
                            move.targetDownloaded,
                        )
                    ) {
                        progress.placed++
                        if (existing.isNotEmpty()) progress.replaced++
                    } else {
                        progress.failed++
                    }
                }
                progress.done++
            }
        } finally {
            logcat {
                "${if (plan.copy) "Copied" else "Moved"} ${progress.placed} of ${plan.moves.size} downloads of " +
                    current.title
            }
            if (!plan.copy) files.removeIfEmpty(current, plan.currentSource, oldDir)
            if (progress.placed == 0) files.removeIfEmpty(target, plan.targetSource, targetDir)
        }
    }

    /**
     * Moves the downloads of [plan] that go onto a free name in one batch ([DownloadFiles.moveBatch]) and counts them in
     * [progress]; returns the old chapter ids it took, each with whether it got there.
     */
    private suspend fun moveBatch(
        plan: DownloadMoves,
        oldDir: UniFile,
        targetDir: UniFile,
        oldFiles: List<UniFile>,
        oldOwners: Map<String, Set<Long>>,
        kept: KeptFiles,
        targetFiles: List<UniFile>,
        targetOwners: Map<String, Set<Long>>,
        progress: MoveProgress,
    ): Map<Long, Boolean> {
        class Candidate(val old: Chapter, val target: Chapter, val file: UniFile, val entry: BatchEntry)
        val candidates = plan.moves.mapNotNull { move ->
            val targetChapter = move.target ?: return@mapNotNull null
            val file = kept.files(move.old, provider.chapterFiles(move.old, oldFiles, oldOwners)) { it.name }
                .firstOrNull() ?: return@mapNotNull null
            // Downloaded there: replaced one by one
            if (provider.chapterFiles(targetChapter, targetFiles, targetOwners).isNotEmpty()) return@mapNotNull null
            val name = file.name ?: return@mapNotNull null
            Candidate(move.old, targetChapter, file, BatchEntry(name, finalName(targetChapter, file)))
        }
        val fits = batchable(candidates.map { it.entry }, targetFiles.mapNotNull { it.name }, targetOwners.keys)
        val chosen = candidates.filterIndexed { index, _ -> fits[index] }
        if (chosen.isEmpty()) return emptyMap()
        val results = files.moveBatch(oldDir, targetDir, chosen.map { it.file to it.entry })
        val taken = HashMap<Long, Boolean>()
        chosen.zip(results).forEach { (candidate, placed) ->
            placed ?: return@forEach
            taken[candidate.old.id] = placed
            if (placed) {
                downloadCache.removeChapter(candidate.old, plan.current)
                downloadCache.addChapter(dirName(candidate.target), targetDir, plan.target)
                progress.placed++
            } else {
                progress.failed++
            }
            progress.done++
        }
        // A file that didn't get there may be back home or under another name: the cache follows what is on disk
        if (taken.values.any { !it }) files.refresh(oldDir to plan.current, targetDir to plan.target)
        return taken
    }

    private fun dirName(chapter: Chapter) = provider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)

    /** The size of each of [chapters]' downloads in [dir], by chapter id. */
    private fun sizes(chapters: List<Chapter>, dir: UniFile, kept: KeptFiles): Map<Long, Long> {
        val sizes = files.sizes(dir)
        return chapters.mapNotNull { chapter ->
            kept.files(chapter, provider.chapterFileNames(chapter)) { it }
                .firstNotNullOfOrNull { sizes[it] }?.let { chapter.id to it }
        }.toMap()
    }

    /** The name [file] gets as [targetChapter]'s download. */
    private fun finalName(targetChapter: Chapter, file: UniFile): String {
        val dirName = provider.getChapterDirName(targetChapter.name, targetChapter.scanlator, targetChapter.url)
        val isCbz = file.isFile && file.extension.equals("cbz", ignoreCase = true)
        return if (isCbz) "$dirName.cbz" else dirName
    }

    /** Puts [file] in place as [targetChapter]'s download; true if it got there. */
    private suspend fun place(
        plan: DownloadMoves,
        oldChapter: Chapter,
        targetChapter: Chapter,
        file: UniFile,
        oldDir: UniFile,
        targetDir: UniFile,
        existing: List<UniFile>,
        replace: Boolean,
    ): Boolean {
        val dirName = provider.getChapterDirName(targetChapter.name, targetChapter.scanlator, targetChapter.url)
        val finalName = finalName(targetChapter, file)
        // Downloaded there since the review, or the user didn't select it for replacing: left alone
        if (existing.isNotEmpty() && !replace) return false

        val placed = if (existing.isEmpty()) {
            if (plan.copy) {
                files.copyAs(file, oldDir, targetDir, finalName)
            } else {
                files.moveAs(file, oldDir, targetDir, finalName)
            }
        } else {
            files.replace(file, oldDir, targetDir, finalName, existing, plan.copy)
        }
        if (placed == null || placed.name != finalName) {
            // Part of it may have happened: whatever a failed step left is put right now, and the cache follows disk
            files.recover(oldDir to plan.current, targetDir to plan.target)
            files.refresh(oldDir to plan.current, targetDir to plan.target)
            return false
        }

        if (!plan.copy) downloadCache.removeChapter(oldChapter, plan.current)
        if (existing.isNotEmpty()) downloadCache.removeChapter(targetChapter, plan.target)
        downloadCache.addChapter(dirName, targetDir, plan.target)
        return true
    }
}
