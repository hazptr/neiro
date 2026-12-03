package neiro.migration

import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.domain.migration.models.MigrationFlag
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import kotlin.time.Clock

/** The reviewed moves for one migration; only checked rows with a target are in [moves]. */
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
 * What [MoveDownloadsToTarget.review] decided: the [moves] to make (null: none), and whether Mihon's Delete may remove
 * the old entry's download folder ([deleteOld] is false when the new entry downloads into the same folder).
 */
class ReviewedDownloads internal constructor(internal val moves: DownloadMoves?, val deleteOld: Boolean)

/**
 * Moves (Migrate) or copies (Copy, when the user asks) the old entry's downloads onto the new entry's matching
 * chapters. [review] plans and asks before the migration changes anything; [invoke] does the file work. Never
 * replaces a download unless the user ticked that row, and then only once the incoming copy is in place.
 */
@Inject
class MoveDownloadsToTarget(
    private val context: Context,
    private val preferences: OldDownloadsPreferences,
    private val uploadsPreferences: ChapterUploadsPreferences,
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val downloadManager: DownloadManager,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val getManga: GetManga,
    private val updateManga: UpdateManga,
    private val requests: DownloadReviewRequests,
    private val files: DownloadFiles,
    private val sourceManager: SourceManager,
) {

    /**
     * The moves for migrating [current] to [target] ([replace]: Migrate, else Copy), asking the user first when any
     * download wouldn't move as planned. Throws [MigrationStopped] when the user stops a bulk run or cancels from the
     * review, and stops a migration of an entry to itself before anything changes ([refuseSameEntry]); never throws
     * otherwise. Call after the target's chapters are synced. Both entries are read again first: the sync may have
     * renamed the target, and its title names its download folder.
     */
    suspend fun review(
        current: Manga,
        target: Manga,
        flags: Set<MigrationFlag>,
        replace: Boolean,
    ): ReviewedDownloads {
        if (current.id == target.id) refuseSameEntry(current)
        return reviewStored(
            current = getManga.await(current.id) ?: current,
            target = getManga.await(target.id) ?: target,
            flags = flags,
            replace = replace,
        )
    }

    /** [review] with [current] and [target] as stored now. */
    private suspend fun reviewStored(
        current: Manga,
        target: Manga,
        flags: Set<MigrationFlag>,
        replace: Boolean,
    ): ReviewedDownloads {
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
        val shared = targetSource != null && sharesFolder(current, currentSource, target, targetSource)
        val leftovers = preferences.action(flags)
        if (leftovers == OldDownloadsAction.DELETE && shared) {
            // Mihon's delete would remove the whole folder, the new entry's downloads with it: it is skipped
            if (downloadManager.getDownloadCount(current) > 0) {
                logcat(LogPriority.WARN) { "${current.title} shares its download folder with the new entry, kept" }
                withContext(Dispatchers.Main) {
                    context.toast(
                        context.stringResource(MR.strings.neiro_migration_downloads_shared_folder, current.title),
                    )
                }
            }
            return ReviewedDownloads(moves = null, deleteOld = false)
        }
        return ReviewedDownloads(
            plan(current, target, currentSource, targetSource, leftovers, shared, replace),
            !shared,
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

    private suspend fun plan(
        current: Manga,
        target: Manga,
        currentSource: Source,
        targetSource: Source?,
        leftovers: OldDownloadsAction,
        shared: Boolean,
        replace: Boolean,
    ): DownloadMoves? {
        if (!(if (replace) preferences.moveToTarget.get() else preferences.copyToTarget.get())) return null
        if (targetSource == null || downloadManager.getDownloadCount(current) == 0) return null
        // Copying what a delete or To Local removes right after is a move
        val copy = !replace && leftovers == OldDownloadsAction.KEEP
        val run = currentCoroutineContext()[MigrationRun]
        val review = try {
            withContext(Dispatchers.IO) {
                buildReview(current, target, currentSource, targetSource, leftovers, copy, shared, run)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Failed to plan the download moves of ${current.title}" }
            null
        } ?: return null

        val moves = if (!DownloadMatcher.needsReview(review.plan)) {
            review.plan
        } else {
            when (val result = requests.ask(review)) {
                is ReviewResult.Confirm -> {
                    run?.allowAnyGroup = result.options.allowAnyGroup
                    run?.groupMapping = result.options.groupMapping
                    result.moves
                }
                ReviewResult.Skip -> return null
                ReviewResult.Stop -> throw MigrationStopped()
                ReviewResult.Cancel -> {
                    currentCoroutineContext()[MigrateDialogRun]?.cancelled()
                    throw MigrationStopped()
                }
            }
        }
        val chosen = moves.filter { it.checked && it.target != null }
        if (chosen.isEmpty()) return null
        return DownloadMoves(current, target, currentSource, targetSource, chosen, copy, replace)
    }

    private fun sharesFolder(current: Manga, currentSource: Source, target: Manga, targetSource: Source) =
        provider.getSourceDirName(currentSource).equals(provider.getSourceDirName(targetSource), ignoreCase = true) &&
            provider.getMangaDirName(current.title).equals(provider.getMangaDirName(target.title), ignoreCase = true)

    private suspend fun buildReview(
        current: Manga,
        target: Manga,
        currentSource: Source,
        targetSource: Source,
        leftovers: OldDownloadsAction,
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
        val targetDownloaded = downloadManager.getDownloadedChapterIds(targets, target).let { downloaded ->
            if (!shared || oldDir == null) return@let downloaded
            // In a shared folder, a file the old chapters use is theirs, not a download of the new entry
            val present = oldDir.listFiles().orEmpty().mapNotNullTo(HashSet()) { it.name }
            val oldNames = old.flatMapTo(HashSet()) { provider.chapterFileNames(it) }
            downloaded.filterTo(HashSet()) { id ->
                val chapter = targets.firstOrNull { it.id == id } ?: return@filterTo true
                provider.chapterFileNames(chapter).any { it in present && it !in oldNames }
            }
        }
        val options = MatchOptions(
            allowAnyGroup = run?.allowAnyGroup ?: (run != null && preferences.anyGroup.get()),
            groupMapping = run?.groupMapping.orEmpty(),
            preferredGroups = uploadsPreferences.effectiveOrder(target),
        )
        // Two sources of one name are told apart by their language
        val sameName = currentSource.name == targetSource.name
        return DownloadReview(
            targetTitle = target.title,
            oldSourceName = if (sameName) currentSource.toString() else currentSource.name,
            targetSourceName = if (sameName) targetSource.toString() else targetSource.name,
            oldChapters = old,
            targets = targets,
            targetDownloaded = targetDownloaded,
            options = options,
            plan = DownloadMatcher.plan(old, targets, targetDownloaded, options),
            leftovers = leftovers,
            copy = copy,
            inRun = run != null,
            sizes = if (copy && oldDir != null) {
                { withContext(Dispatchers.IO) { sizes(old, oldDir) } }
            } else {
                null
            },
        )
    }

    /**
     * Does the file work for [reviewed]'s moves, then puts the new entry in the library (and, migrating, takes the old
     * one out) as the migration does next, so a cancel after the files moved never leaves them with an entry outside
     * the library. Waiting for other file work can be cancelled; once the moves start, they and the library update
     * finish. Never throws otherwise.
     */
    suspend operator fun invoke(reviewed: ReviewedDownloads) {
        val moves = reviewed.moves ?: return
        withContext(Dispatchers.IO) {
            try {
                files.withFileLock { move(moves) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to move downloads of ${moves.current.title} to the new entry" }
                return@withContext
            }
            withContext(NonCancellable) {
                try {
                    updateManga.awaitAll(
                        listOfNotNull(
                            MangaUpdate(moves.current.id) { favoriteAt = null }.takeIf { moves.replace },
                            MangaUpdate(moves.target.id) {
                                favoriteAt = moves.current.favoriteAt?.takeIf { moves.replace } ?: Clock.System.now()
                            },
                        ),
                    )
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to put ${moves.target.title} in the library" }
                }
            }
        }
    }

    private suspend fun move(plan: DownloadMoves) {
        val current = plan.current
        val target = plan.target
        val oldDir = provider.findMangaDir(current.title, plan.currentSource) ?: return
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
        val oldOwners = owners(getChaptersByMangaId.await(current.id))
        val targetOwners = owners(getChaptersByMangaId.await(target.id))

        var placed = 0
        plan.moves.forEach { move ->
            val targetChapter = move.target ?: return@forEach
            val file = filesOf(move.old, oldFiles, oldOwners).firstOrNull() ?: return@forEach
            val existing = filesOf(targetChapter, targetDir.listFiles().orEmpty().toList(), targetOwners)
                // In a shared folder the old file can be the target's own copy
                .filterNot { it.uri == file.uri }
            if (place(plan, move.old, targetChapter, file, oldDir, targetDir, existing, move.targetDownloaded)) {
                placed++
            }
        }
        logcat { "${if (plan.copy) "Copied" else "Moved"} $placed of ${plan.moves.size} downloads of ${current.title}" }

        if (!plan.copy) files.removeIfEmpty(current, plan.currentSource, oldDir)
        if (placed == 0) files.removeIfEmpty(target, plan.targetSource, targetDir)
    }

    /** The size of each of [chapters]' downloads in [dir], by chapter id. */
    private fun sizes(chapters: List<Chapter>, dir: UniFile): Map<Long, Long> {
        val sizes = files.sizes(dir)
        return chapters.mapNotNull { chapter ->
            provider.chapterFileNames(chapter).firstNotNullOfOrNull { sizes[it] }?.let { chapter.id to it }
        }.toMap()
    }

    /** File name to the ids of the chapters that may use it. */
    private fun owners(chapters: List<Chapter>): Map<String, Set<Long>> {
        val owners = HashMap<String, MutableSet<Long>>()
        chapters.forEach { chapter ->
            provider.chapterFileNames(chapter).forEach { owners.getOrPut(it) { HashSet() } += chapter.id }
        }
        return owners
    }

    /**
     * [chapter]'s files among [files], in the order of its valid names: the exact names if any is there, else names
     * that differ only in case, never a file whose exact name belongs to another chapter.
     */
    private fun filesOf(chapter: Chapter, files: List<UniFile>, owners: Map<String, Set<Long>>): List<UniFile> {
        val names = provider.chapterFileNames(chapter)
        val exact = names.flatMap { name -> files.filter { it.name == name } }.distinctBy { it.uri }
        if (exact.isNotEmpty()) return exact
        return names.flatMap { name ->
            files.filter { file ->
                val fileName = file.name ?: return@filter false
                fileName.equals(name, ignoreCase = true) && owners[fileName].orEmpty().all { it == chapter.id }
            }
        }.distinctBy { it.uri }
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
        val isCbz = file.isFile && file.extension.equals("cbz", ignoreCase = true)
        val finalName = if (isCbz) "$dirName.cbz" else dirName
        // Downloaded there since the review, or the user didn't tick it for replacing: left alone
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
