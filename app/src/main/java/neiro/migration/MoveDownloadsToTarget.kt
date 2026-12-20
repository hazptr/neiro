package neiro.migration

import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.Inject
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.domain.migration.models.MigrationFlag
import neiro.downloads.FolderRef
import neiro.downloads.HiddenRow
import neiro.downloads.MigratedRows
import neiro.downloads.MigrationEnd
import neiro.downloads.MoveFile
import neiro.downloads.MovedRow
import neiro.downloads.NotOnSource
import neiro.downloads.Outcome
import neiro.downloads.Place
import neiro.downloads.SeriesRef
import neiro.downloads.fileName
import neiro.downloads.isCbz
import neiro.downloads.ownFileName
import neiro.downloads.validNames
import neiro.series.SeriesKey
import neiro.uploads.ChapterUploads
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal
import java.io.IOException
import java.text.NumberFormat
import java.util.TreeMap
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * What [MoveDownloadsToTarget.plan] decided for one migration: take [current]'s downloads to [target] ([replace]:
 * Migrate, else Copy), or nothing ([NONE]). [current] and [target] are the entries as stored before the migration
 * changed them.
 */
class PlannedDownloads internal constructor(
    internal val current: Manga?,
    internal val target: Manga?,
    internal val currentSource: Source? = null,
    internal val targetSource: Source? = null,
    /** Migrate (the old entry leaves the library) rather than Copy. */
    internal val replace: Boolean = false,
    /** Rows take the old chapters' read state, bookmark and progress (the Chapters option). */
    internal val chapterState: Boolean = true,
    /** The library change ending the migration, once the downloads are settled. */
    internal val end: MigrationEnd? = null,
) {
    /** Counts for the closing message, in chapters. */
    internal val counts = DownloadCounts(copy = !replace)

    /** The file work took over [end], which it, or the recovery after the app stopped, makes once its files settle. */
    @Volatile internal var endHandedOver = false

    /**
     * Some downloads couldn't go and are still with the old entry, which stays in the library so they stay in sight;
     * Mihon's take-out of the old entry asks this.
     */
    val keepsOld: Boolean
        get() = counts.failed > 0

    /**
     * Mihon's delete of the whole old download folder never runs: every download goes to the new entry, and what
     * couldn't stays with the old one. Kept so Mihon's delete line stays one line.
     */
    val deleteOld: Boolean
        get() = false

    internal companion object {
        /** Nothing happens to the downloads. */
        val NONE = PlannedDownloads(current = null, target = null)
    }
}

/** What the file work did, in downloads: onto the new entry ([placed]), and those that didn't get there ([failed]). */
internal class DownloadCounts(val copy: Boolean) {
    @Volatile var placed = 0

    @Volatile var failed = 0

    /** Of [placed], those that became unmatched rows, by the series (id) they went to. */
    val unmatched = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    operator fun plusAssign(other: DownloadCounts) {
        placed += other.placed
        failed += other.failed
        other.unmatched.forEach { (id, count) -> unmatched.merge(id, count, Int::plus) }
    }

    /** The series Review opens: the one with the most unmatched rows, null when there are none. */
    val review: Long? get() = unmatched.entries.filter { it.value > 0 }.maxByOrNull { it.value }?.key
}

/** The parts of a closing message. */
internal enum class MessagePart { MOVED, COPIED, NOT_MOVED, NOT_COPIED, MOVED_SHORT, COPIED_SHORT, UNMATCHED }

/**
 * The closing message for [counts] ("148 downloads moved", "148 downloads copied · 2 downloads not copied"), each part
 * [format]ted with its count, a part of zero left out; with unmatched rows "136 moved · 12 unmatched". Null when
 * nothing happened.
 */
internal fun downloadsMessage(counts: DownloadCounts, format: (MessagePart, Int) -> String): String? {
    if (counts.placed == 0 && counts.failed == 0) return null
    val unmatched = counts.unmatched.values.sum()
    val placed = if (unmatched > 0) {
        listOfNotNull(
            (counts.placed - unmatched).takeIf { it > 0 }
                ?.let { format(if (counts.copy) MessagePart.COPIED_SHORT else MessagePart.MOVED_SHORT, it) },
            format(MessagePart.UNMATCHED, unmatched),
        )
    } else {
        listOfNotNull(
            counts.placed.takeIf {
                it > 0
            }?.let { format(if (counts.copy) MessagePart.COPIED else MessagePart.MOVED, it) },
        )
    }
    return (
        placed + listOfNotNull(
            counts.failed.takeIf { it > 0 }
                ?.let { format(if (counts.copy) MessagePart.NOT_COPIED else MessagePart.NOT_MOVED, it) },
        )
        ).joinToString(" · ")
}

/** [downloadsMessage] in the app's words, numbers formatted for the locale. */
internal fun downloadsMessage(context: Context, counts: DownloadCounts): String? {
    val numbers = NumberFormat.getIntegerInstance()
    return downloadsMessage(counts) { part, count ->
        val plural = when (part) {
            MessagePart.MOVED -> MR.plurals.neiro_migration_downloads_moved
            MessagePart.COPIED -> MR.plurals.neiro_migration_downloads_copied
            MessagePart.NOT_MOVED -> MR.plurals.neiro_migration_downloads_not_moved
            MessagePart.NOT_COPIED -> MR.plurals.neiro_migration_downloads_not_copied
            MessagePart.MOVED_SHORT -> MR.plurals.neiro_match_moved
            MessagePart.COPIED_SHORT -> MR.plurals.neiro_match_copied
            MessagePart.UNMATCHED -> MR.plurals.neiro_match_unmatched
        }
        context.pluralStringResource(plural, count, numbers.format(count))
    }
}

/**
 * One message per migration, or per bulk run: what happened to the downloads, said when the migration's (or the
 * run's) coroutine has ended, however it ended, so a later step failing or a cancel can't swallow it.
 */
internal class DownloadsAnnouncer(private val context: Context, private val messages: MigrationMessages) {

    /** Adds [planned]'s counts to what the current migration, or its bulk run, says when it ends. */
    suspend fun register(planned: PlannedDownloads) {
        val coroutineContext = currentCoroutineContext()
        val job = coroutineContext[Job]
        val run = coroutineContext[MigrationRun]
        val summary = run?.summary ?: Summary()
        val first = summary.add(planned)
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

    /** Says what [summary]'s migrations did, once. */
    private fun say(summary: Summary) {
        if (!summary.markSaid()) return
        val total = summary.total()
        val message = downloadsMessage(context, total) ?: return
        // Review: the series with the most unmatched rows; the others show their chip
        val review = total.review?.let { mangaId ->
            MigrationMessage.Action(context.stringResource(MR.strings.neiro_match_review)) {
                neiro.match.matchGraph().matchRequests.open(neiro.match.MatchRequest.Sheet(mangaId))
            }
        }
        messages.messages.trySend(MigrationMessage(message, review))
    }

    /** The outermost coroutine of the bulk run [run] that [job] belongs to: it ends with the run. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun runJob(job: Job, run: MigrationRun): Job {
        var current = job
        while (true) {
            val parent = current.parent
            if (parent !is CoroutineScope || parent.coroutineContext[MigrationRun] !== run) return current
            current = parent
        }
    }

    /** The migrations one message covers. */
    class Summary {
        private val planned = mutableListOf<PlannedDownloads>()

        private var said = false

        /** True the first time. */
        @Synchronized
        fun markSaid(): Boolean = !said.also { said = true }

        /** True for the first one. */
        @Synchronized
        fun add(item: PlannedDownloads): Boolean {
            planned += item
            return planned.size == 1
        }

        @Synchronized
        fun total(): DownloadCounts {
            val total = DownloadCounts(copy = planned.any { it.counts.copy })
            planned.forEach { total += it.counts }
            return total
        }
    }
}

/**
 * Takes the old entry's downloads along when the user chose to ([MigrateDownloadsPreferences.downloads]), without a
 * question: each download that is exactly one of the new entry's chapters ([MigrationPlan]) and has no download there
 * moves onto it; every other one moves into the new entry's folder under the name only its own row gives and becomes
 * a row of its own, labelled with the old source ([MigratedRows]). Copy does the same with copies, the old entry keeps
 * its own. A download an earlier run, stopped or finished, already put there byte for byte is done and goes nowhere.
 * Never replaces a download; a file that can't move stays with the old entry, which then stays in the library. A Local
 * source series gets nothing: Local reads its own folder, not the downloads. The files go as one journaled batch
 * ([neiro.downloads.DownloadMoves]) holding both series' folder locks, each row added once its file is placed.
 */
@Inject
class MoveDownloadsToTarget(
    private val context: Context,
    private val preferences: MigrateDownloadsPreferences,
    private val uploadsPreferences: ChapterUploadsPreferences,
    private val libraryPreferences: LibraryPreferences,
    private val provider: DownloadProvider,
    private val downloadManager: DownloadManager,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val getManga: GetManga,
    private val messages: MigrationMessages,
    private val files: DownloadFiles,
    private val ends: MigrationEnds,
    private val chapterRepository: ChapterRepository,
    private val sourceManager: SourceManager,
    private val sourcePreferences: SourcePreferences,
) {

    private val announcer = DownloadsAnnouncer(context, messages)

    /**
     * What happens to [current]'s downloads when it migrates to [target] ([replace]: Migrate, else Copy). Stops a
     * migration of an entry to itself before anything changes, through Mihon's catch-all ("Same series, skipped");
     * never throws otherwise. Both entries are read again first: the sync may have renamed the target, and its title
     * names its download folder.
     */
    suspend fun plan(current: Manga, target: Manga, replace: Boolean): PlannedDownloads {
        if (current.id == target.id) {
            val message = context.stringResource(MR.strings.neiro_migration_same_series)
            logcat(LogPriority.WARN) { "Not migrating ${current.title}: $message" }
            messages.messages.trySend(MigrationMessage(message))
            throw IllegalStateException(message)
        }
        if (!preferences.downloads.get() || target.isLocal()) return PlannedDownloads.NONE
        val stored = getManga.await(target.id) ?: target
        val old = getManga.await(current.id) ?: current
        val flags = sourcePreferences.migrationFlags.get()
        return PlannedDownloads(
            current = old,
            target = stored,
            // An uninstalled extension's stub names the same download folder
            currentSource = sourceManager.getOrStub(current.source),
            targetSource = sourceManager.get(stored.source),
            replace = replace,
            chapterState = MigrationFlag.CHAPTER in flags,
            // What Mihon's migration writes after the files (its cover, flags and notes steps, then the library)
            end = MigrationEnd(
                current = old.id,
                target = stored.id,
                replace = replace,
                favoriteAt = (old.favoriteAt?.takeIf { replace } ?: Clock.System.now()).toEpochMilliseconds(),
                chapterFlags = old.chapterFlags,
                viewerFlags = old.viewerFlags,
                notes = old.notes.takeIf { MigrationFlag.NOTES in flags },
                cover = MigrationFlag.CUSTOM_COVER in flags,
            ),
        )
    }

    /**
     * Migrating, cancels the old entry's queued downloads; then, when it has downloads, does the file work, then makes
     * the library change the migration makes next ([MigrationEnd]: the new entry in the library, and, migrating, the
     * old one out unless downloads stay with it), so a cancel after the files changed never leaves them with an entry
     * outside the library. The file work makes it once its files settle, and when the app stops first, the recovery
     * does. File work that stops short counts what it didn't place as not moved: those stay with the old entry. Waiting
     * for other file work can be cancelled; once the file work starts, it and the library change finish. Never throws
     * otherwise. What happened is said once the migration (or its bulk run) ends.
     */
    suspend operator fun invoke(planned: PlannedDownloads) {
        val current = planned.current ?: return
        val target = planned.target ?: return
        if (planned.replace) cancelQueued(current)
        val currentSource = planned.currentSource ?: return
        val targetSource = planned.targetSource ?: return
        val total = downloadManager.getDownloadCount(current)
        if (total == 0) return
        announcer.register(planned)
        val counts = planned.counts
        withContext(Dispatchers.IO) {
            var started = false
            var moved: Result<Unit>? = null
            try {
                files.awaitSweep()
                val folders = listOf(files.ref(currentSource, current.title), files.ref(targetSource, target.title))
                files.withFolders(folders) {
                    started = true
                    withContext(NonCancellable) {
                        moved = runCatching { move(planned, current, target, currentSource, targetSource, counts) }
                    }
                }
                moved?.getOrThrow()
            } catch (e: Exception) {
                // Only the hand-back into a cancelled caller throws once the work ran; what must follow it still runs
                if (e is CancellationException && moved == null) throw e
                if (e !is CancellationException) {
                    logcat(LogPriority.ERROR, e) { "Failed to move downloads of ${current.title}" }
                }
            }
            if (!started) return@withContext
            withContext(NonCancellable) {
                if (moved?.isSuccess != true) counts.failed = maxOf(counts.failed, total - counts.placed, 1)
                val end = planned.end
                if (end == null || planned.endHandedOver) return@withContext
                try {
                    ends.end(end, counts.placed, counts.failed, recovered = false)
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to put ${target.title} in the library" }
                }
            }
        }
    }

    /** Cancels [current]'s queued downloads: it leaves the library. */
    private suspend fun cancelQueued(current: Manga) {
        downloadManager.getQueuedDownloadsByChapterId()
            .values
            .filter { it.manga.id == current.id }
            .takeIf { it.isNotEmpty() }
            ?.let { downloadManager.cancelQueuedDownloads(it) }
    }

    private suspend fun move(
        planned: PlannedDownloads,
        current: Manga,
        target: Manga,
        currentSource: Source,
        targetSource: Source,
        counts: DownloadCounts,
    ) {
        val copy = !planned.replace
        val oldDir = provider.findMangaDir(current.title, currentSource)
            ?: throw IOException("No download folder for ${current.title}")
        val targetDir = provider.getMangaDir(target.title, targetSource).getOrThrow()
        val oldPlace = Place(
            FolderRef(provider.getSourceDirName(currentSource), oldDir.name ?: throw IOException("Unnamed folder")),
            oldDir.uri.toString(),
        )
        val targetPlace = Place(
            FolderRef(provider.getSourceDirName(targetSource), targetDir.name ?: throw IOException("Unnamed folder")),
            targetDir.uri.toString(),
        )
        // Whatever an interrupted earlier move left in either folder is put right first
        files.recover(oldPlace, targetPlace)
        val shared = files.fs.sameFolder(oldPlace.uri, targetPlace.uri)

        val oldChapters = chapterRepository.getChapterByMangaId(current.id).sortedBy { it.sourceOrder }
        val oldFiles = listed(oldDir) ?: throw IOException("Couldn't list ${oldPlace.ref}")
        val old = downloads(current, oldChapters, oldFiles.keys)
        if (old.isEmpty()) throw IOException("None of the downloads of ${current.title} found in ${oldPlace.ref}")
        val targetChapters = chapterRepository.getChapterByMangaId(target.id)
        val targetNames = if (shared) {
            oldFiles.keys
        } else {
            listed(targetDir)?.keys
                ?: throw IOException("Couldn't list ${targetPlace.ref}")
        }
        val targetKept = NotOnSource.keptNow(target)
        val targetFiles = NotOnSource.files(target, targetChapters, targetNames)
        val oldNames = old.values.mapTo(HashSet()) { it.lowercase() }
        val targetDownloaded = targetChapters.filterTo(HashSet()) { chapter ->
            // In a folder both entries share, a file the old entry's downloads use is theirs
            targetFiles.fileOf(chapter)?.let { !(shared && it.lowercase() in oldNames) } == true
        }.mapTo(HashSet()) { it.id }
        val listedTargets = targetChapters.filter { it.url !in targetKept }.sortedBy { it.sourceOrder }

        val plan = MigrationPlan.of(
            old = old.keys.toList(),
            targets = listedTargets,
            targetDownloaded = targetDownloaded,
            oldLanguage = currentSource.language,
            targetLanguage = targetSource.language,
        )
        // A merge whose name turns out taken goes as a row instead, so its URL is set aside too
        val rowUrls = MigratedRows.urls(
            plan.rows + plan.merges.keys,
            targetChapters.map { it.url } + NotOnSource.store.of(SeriesKey.of(target)).keys,
            currentSource.id,
        )
        val oldList = old.keys.toList()
        // Two sources of one name are told apart by their language; a row the old entry got from a migration keeps its
        val origin = if (currentSource.name == targetSource.name) currentSource.toString() else currentSource.name
        val currentKept = NotOnSource.keptNow(current)
        val disallowNonAscii = libraryPreferences.disallowNonAsciiFilenames.get()
        val targetByUrl = targetChapters.associateBy { it.url }

        // Where an earlier run, stopped or finished, may have put this download: its exact chapter's download, or the
        // rows earlier migrations from this source made of it
        fun copiesOf(chapter: Chapter): List<String> {
            val earlier = MigratedRows.earlier(chapter, targetByUrl.keys, currentSource.id).mapNotNull(targetByUrl::get)
            return (listOfNotNull(plan.onDownloaded[chapter]) + earlier).mapNotNull(targetFiles::fileOf)
        }
        fun asRow(chapter: Chapter, name: String): MoveFile {
            val row = MigratedRows.row(
                old = chapter,
                mangaId = target.id,
                url = rowUrls.getValue(chapter.id),
                sourceOrder = MigrationPlan.rowOrder(chapter, oldList, listedTargets),
                oldLanguage = currentSource.language,
                chapterState = planned.chapterState,
            )
            return MoveFile(
                original = name,
                final = provider.ownFileName(row, name.isCbz, disallowNonAscii),
                row = MovedRow(row.url, currentKept[chapter.url]?.origin ?: origin, HiddenRow.of(row)),
                copies = copiesOf(chapter),
            )
        }
        val moves = old.mapNotNull { (chapter, name) ->
            if (name !in oldFiles) return@mapNotNull null
            val merge = plan.merges[chapter]
            when {
                merge != null ->
                    MoveFile(name, provider.fileName(merge, name.isCbz), null, asRow(chapter, name), copiesOf(chapter))
                chapter in plan.rows -> asRow(chapter, name)
                else -> null
            }
        }
        // Names the new entry's chapters read as their downloads: never a row's
        val reserved = listedTargets.flatMap { provider.validNames(it) }

        val mark = TimeSource.Monotonic.markNow()
        messages.progress(MoveProgress(0, moves.size, if (copy) MoveKind.COPY else MoveKind.MOVE))
        try {
            val merging = plan.merges.values.mapTo(HashSet()) { it.id }
            downloadManager.getQueuedDownloadsByChapterId()
                .filter { (id, _) -> id in merging }
                .values.toList()
                .takeIf { it.isNotEmpty() }
                ?.let { downloadManager.cancelQueuedDownloads(it) }
            planned.endHandedOver = true
            val outcomes = files.moves.move(
                origin = oldPlace,
                target = targetPlace,
                files = moves,
                keep = copy,
                reserved = reserved,
                series = SeriesRef(target.source, target.url),
                migration = planned.end,
                onEach = { done, total ->
                    messages.progress(MoveProgress(done, total, if (copy) MoveKind.COPY else MoveKind.MOVE))
                },
                resync = { files.refresh(oldDir to current, targetDir to target) },
            )
            outcomes.forEach { if (it == Outcome.PLACED) counts.placed++ else counts.failed++ }
            // The rows this run made (a match whose name was taken included) are its unmatched downloads
            val made = NotOnSource.keptNow(target).keys.count { it in rowUrls.values }
            if (made > 0) counts.unmatched[target.id] = made
        } finally {
            messages.progress(null)
            logcat(LogPriority.INFO) {
                "${if (copy) "Copied" else "Moved"} ${counts.placed} of ${moves.size} downloads of ${current.title} " +
                    "in ${mark.elapsedNow()}"
            }
            if (counts.placed > 0) seedGroupOrder(target)
            if (!copy && !shared) files.removeIfEmpty(current, currentSource, oldDir)
            if (counts.placed == 0) files.removeIfEmpty(target, targetSource, targetDir)
        }
    }

    /** [dir]'s entries by name, without our own files in flight and the downloader's temporary folders. */
    private fun listed(dir: UniFile): Map<String, UniFile>? = dir.listFiles()?.mapNotNull { file ->
        val name = file.name ?: return@mapNotNull null
        if (name.startsWith('.') || name.endsWith(Downloader.TMP_DIR_SUFFIX)) null else name to file
    }?.toMap()

    /**
     * [manga]'s downloads among its folder's [names], as the app finds them ([NotOnSource.files]): chapter to file
     * name. A file two chapters find goes with the one whose names fit it best, then the first in list order.
     */
    private suspend fun downloads(
        manga: Manga,
        chapters: List<Chapter>,
        names: Collection<String>,
    ): Map<Chapter, String> {
        val kept = NotOnSource.files(manga, chapters, names)
        val byFile = TreeMap<String, Chapter>(String.CASE_INSENSITIVE_ORDER)
        chapters.forEach { chapter ->
            val file = kept.fileOf(chapter) ?: return@forEach
            val other = byFile[file]
            if (other == null || fit(chapter, file) < fit(other, file)) byFile[file] = chapter
        }
        return byFile.entries.associate { (file, chapter) -> chapter to file }
            .toList().sortedBy { it.first.sourceOrder }.toMap()
    }

    private fun fit(chapter: Chapter, file: String): Int =
        provider.validNames(chapter).indexOfFirst { it.equals(file, ignoreCase = true) }.let {
            if (it < 0) Int.MAX_VALUE else it
        }

    /**
     * Seeds [target]'s group order from the groups its downloads now sit on, when it has no order of its own
     * ([ChapterUploads.orderFromDownloads]), so One per chapter shows the downloads; an order the user set is never
     * touched.
     */
    private suspend fun seedGroupOrder(target: Manga) {
        try {
            val order = uploadsPreferences.titleOrder(target)
            if (order.get().isNotEmpty()) return
            val chapters = getChaptersByMangaId.await(target.id)
            val downloaded = downloadManager.getDownloadedChapterIds(chapters, target)
            val seeded = ChapterUploads.orderFromDownloads(
                chapters.filter { it.id in downloaded },
                uploadsPreferences.preferredGroups.get(),
            )
            if (seeded.isNotEmpty()) order.set(seeded)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Failed to seed the group order of ${target.title}" }
        }
    }
}
