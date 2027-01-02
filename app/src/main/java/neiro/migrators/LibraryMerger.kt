package neiro.migrators

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.model.hasCustomCover
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.domain.manga.model.toDomain
import neiro.chapters.chapterNumber
import neiro.data.db.NeiroDb
import neiro.details.asGiven
import neiro.details.sourceTitle
import neiro.downloads.MigrationEnd
import neiro.downloads.StoredFolders
import neiro.explorer.DownloadsExplorerRoute
import neiro.look.counted
import neiro.migration.DownloadFiles
import neiro.migration.DownloadFolders
import neiro.migration.TakesAlong
import neiro.track.AutoTracking
import neiro.pill.PillMessage
import neiro.pill.PillMessages
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRemoteUpdate
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal
import kotlin.time.Clock

/**
 * Carries out a [MigrationPlan]: moves keepers into the target source, gives them the migrator's details and merges
 * the other entries into them. The merge follows Mihon's `MigrateMangaUseCase` (chapter state, categories, trackers
 * through [EnhancedTracker.migrateTrack], custom cover, notes) without its network refresh and download handling, so
 * it can run unattended: the keeper's chapters are refreshed by the next library update, which carries read state
 * over by chapter number. The files stay in the old source's folder, and the user is told how many ([sayLeft]): Manage
 * downloads lists the folder, and its Move to… takes them to the entry.
 */
@Inject
class LibraryMerger(
    private val store: MigratorStore,
    private val mangaRepository: MangaRepository,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val chapterRepository: ChapterRepository,
    private val getCategories: GetCategories,
    private val getTracks: GetTracks,
    private val trackRepository: TrackRepository,
    private val trackerManager: TrackerManager,
    private val sourceManager: SourceManager,
    private val coverCache: CoverCache,
    private val downloadManager: DownloadManager,
    private val libraryPreferences: LibraryPreferences,
    private val downloadFiles: DownloadFiles,
    private val folders: StoredFolders,
    private val messages: PillMessages,
    private val takesAlong: TakesAlong,
    private val autoTracking: AutoTracking,
    private val db: NeiroDb,
    private val context: Context,
) {

    private val enhancedTrackers by lazy { trackerManager.trackers.filterIsInstance<EnhancedTracker>() }

    internal suspend fun apply(plan: MigrationPlan, target: Source, results: Map<Long, SManga>) {
        val left = leftBehind(plan, target)
        val moved = plan.groups.filter { it.moved }
        val urls = moved.associate { it.keeperId to it.url }
        autoTracking.whileMoving(urls.keys) { store.move(target.id, urls) }
        // Before the rest, which may fail
        sayLeft(left)
        // One that fails holds up neither the others nor the queue
        var failure: Exception? = null
        for (group in plan.groups) {
            try {
                settle(group, target, results[group.detailsFrom])
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Source migrator couldn't finish entry ${group.keeperId}" }
                failure = failure ?: e
            }
        }
        // Last, as it starts what is queued again: the folder takes the title the series has now
        if (target is HttpSource) {
            downloadManager.moveQueued(moved.map { mangaRepository.getMangaById(it.keeperId) }, target)
        }
        failure?.let { throw it }
    }

    private suspend fun settle(group: MergeGroup, target: Source, details: SManga?) {
        val keeper = mangaRepository.getMangaById(group.keeperId)
        details?.let { updateDetails(keeper.asGiven(), it) }
        if (group.members.isEmpty()) return
        val members = group.members.map { mangaRepository.getMangaById(it) }
        // Read again: with its new details
        merge(mangaRepository.getMangaById(group.keeperId), members, target)
    }

    /** How many downloads the entries of [plan] have in folders other than the ones their keepers have in [target]. */
    private suspend fun leftBehind(plan: MigrationPlan, target: Source): Int {
        fun folder(manga: Manga, source: Source) =
            folders.ref(source, manga.sourceTitle).let { it.source.lowercase() to it.series.lowercase() }
        val leaving = plan.groups.flatMap { group ->
            val keeper = mangaRepository.getMangaById(group.keeperId)
            val going = group.members.map { mangaRepository.getMangaById(it) } + listOf(keeper).filter { group.moved }
            going.filter { folder(it, sourceManager.getOrStub(it.source)) != folder(keeper, target) }
        }
        if (leaving.isEmpty()) return 0
        downloadFiles.awaitIndex()
        return leaving.distinctBy { folder(it, sourceManager.getOrStub(it.source)) }
            .sumOf { downloadManager.getDownloadCount(it) }
    }

    private fun sayLeft(count: Int) {
        val text = context.counted(MR.plurals.neiro_migration_downloads_not_moved, count) ?: return
        logcat(LogPriority.WARN) { "Source migrator left $count downloads in the old source's folders" }
        messages.messages.trySend(
            PillMessage(
                text,
                PillMessage.Action(context.stringResource(MR.strings.neiro_explorer_manage)) { navigator ->
                    navigator.push(DownloadsExplorerRoute())
                },
            ),
        )
    }

    /** Mihon's `UpdateMangaFromRemote.awaitUpdateFromSource` for an automatic fetch. */
    private suspend fun updateDetails(local: Manga, remote: SManga) {
        val remoteTitle = try {
            remote.title
        } catch (_: UninitializedPropertyAccessException) {
            ""
        }
        val title = remoteTitle.takeIf {
            it.isNotEmpty() && it != local.title && (!local.favorite || libraryPreferences.updateMangaTitles.get())
        }
        val coverLastModified = when {
            remote.thumbnail_url.isNullOrEmpty() -> null

            local.thumbnailUrl == remote.thumbnail_url -> null

            local.isLocal() -> Clock.System.now()

            local.hasCustomCover(coverCache) -> {
                coverCache.deleteFromCache(local, false)
                null
            }

            else -> {
                coverCache.deleteFromCache(local, false)
                Clock.System.now()
            }
        }
        if (title != null) DownloadFolders.beforeRenaming(local, title)
        val updated = mangaRepository.updateRemote(
            MangaRemoteUpdate(
                id = local.id,
                title = title,
                coverLastModified = coverLastModified,
                author = remote.author,
                artist = remote.artist,
                description = remote.description,
                genre = remote.genres.ifEmpty { null },
                thumbnailUrl = remote.thumbnail_url?.takeIf { it.isNotEmpty() },
                // A migrator may only set the url and title; what it leaves unset keeps what the entry had
                altTitles = remote.altTitles.ifEmpty { local.altTitles },
                banner = remote.banner?.takeIf { it.isNotEmpty() } ?: local.banner,
                language = remote.language?.takeIf { it.isNotEmpty() }?.lowercase() ?: local.language,
                contentRating = remote.contentRating?.toDomain() ?: local.contentRating,
                rating = remote.rating?.toDomain() ?: local.rating,
                preferredReadingMode = remote.readingMode?.toDomain() ?: local.preferredReadingMode,
                originalLanguage = remote.originalLanguage?.ifEmpty { null }?.lowercase() ?: local.originalLanguage,
                externalLinks = remote.externalLinks.toDomain().ifEmpty { local.externalLinks },
                extraInfo = remote.extraInfo.toDomain().ifEmpty { local.extraInfo },
                trackers = remote.trackers.toDomain().ifEmpty { local.trackers },
                stats = remote.stats.takeIf { it != SManga.Stats() }?.toDomain() ?: local.stats,
                status = remote.status.takeIf { it != SManga.UNKNOWN }?.let(MangaStatus::fromCode) ?: local.status,
                updateStrategy = if (remote.initialized) remote.update_strategy else local.updateStrategy,
                // An uninitialized result has the next library update fetch the details
                initialized = local.initialized && remote.initialized,
                memo = remote.memo.takeIf { it.isNotEmpty() } ?: local.memo,
            ),
        )
        if (updated && title != null) downloadManager.renameManga(local, title)
    }

    private suspend fun merge(keeper: Manga, members: List<Manga>, target: Source) {
        val keeperChapters = getChaptersByMangaId.await(keeper.id).map { it.state() }
        val memberChapters = members.map { member -> getChaptersByMangaId.await(member.id).map { it.state() } }
        val marks = mergeChapterStates(keeperChapters, memberChapters).map { change ->
            ChapterUpdate(change.id) {
                read = change.read
                bookmark = change.bookmark
                lastPageRead = change.lastPageRead
            }
        }

        val categories = (listOf(keeper) + members).flatMap { getCategories.await(it.id) }.map { it.id }.distinct()

        val trackers = getTracks.await(keeper.id).mapTo(HashSet()) { it.trackerId }
        val tracks = members.flatMap { member ->
            val memberSource = sourceManager.get(member.source)
            getTracks.await(member.id).mapNotNull { track ->
                if (!trackers.add(track.trackerId)) return@mapNotNull null
                val moved = track.copy(mangaId = keeper.id)
                enhancedTrackers.firstOrNull { it.isTrackFrom(moved, member, memberSource) }
                    ?.migrateTrack(moved, keeper, target)
                    ?: moved
            }
        }

        val since = keeper.favoriteAt ?: members.mapNotNull { it.favoriteAt }.minOrNull() ?: Clock.System.now()
        val ends = members.map { member ->
            MigrationEnd(
                current = member.id,
                target = keeper.id,
                replace = true,
                favoriteAt = since.toEpochMilliseconds(),
                chapterFlags = member.chapterFlags,
                viewerFlags = member.viewerFlags,
                notes = member.notes,
                cover = true,
            )
        }
        // All or nothing: the extension's next load goes on where this one failed or was killed. By the repositories, as
        // Mihon's interactors keep a failure to themselves
        db.transaction {
            chapterRepository.updateAll(marks)
            if (categories.isNotEmpty()) mangaRepository.setMangaCategories(keeper.id, categories)
            if (tracks.isNotEmpty()) trackRepository.upsertAll(tracks)
            ends.forEach { check(takesAlong(it, leaves = true, keepsOwn = true)) { "The library couldn't be changed" } }
        }
    }

    private fun tachiyomi.domain.chapter.model.Chapter.state() =
        ChapterState(id, url, chapterNumber, read, bookmark, lastPageRead)
}
