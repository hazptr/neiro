package neiro.migration

import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import neiro.chapters.LockedFilterPreferences
import neiro.downloads.MigrationEnd
import neiro.readinglog.ReadingLog
import neiro.track.AutoTracking
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.MangaUpdate
import kotlin.time.Instant

/**
 * The one list of what a series takes along to its row at another source, whoever takes it there: Mihon's migration, its
 * recovery ([MigrationEnds]) or a source migrator's merge ([neiro.migrators.LibraryMerger]). A new thing kept per series
 * goes in here, or it stays behind.
 *
 * Not in it: the marks, categories and links, which come before and which a merge joins in its own way, the downloads
 * ([MoveDownloadsToTarget]), and what is of the old source: how its uploads are shown, and what was read off it.
 */
@Inject
class TakesAlong(
    private val getManga: GetManga,
    private val updateManga: UpdateManga,
    private val coverCache: CoverCache,
    private val readingLog: ReadingLog,
    private val lockedFilter: LockedFilterPreferences,
    private val autoTracking: AutoTracking,
) {
    /**
     * Makes [end]'s library change, and all the rest with it. The old one [leaves] the library, or stays with the
     * downloads that couldn't go. With [keepsOwn] what the new one has of its own stays: its cover and notes, and its
     * list and reader settings if it is in the library already. False, with nothing but the cover there, when the
     * library couldn't be changed.
     */
    suspend operator fun invoke(
        end: MigrationEnd,
        leaves: Boolean,
        keepsOwn: Boolean = false,
        withTracking: Boolean = false,
    ): Boolean {
        val old = getManga.await(end.current)
        val new = getManga.await(end.target)
        val takesSettings = !keepsOwn || new?.favorite != true
        if (new != null && end.cover && coverCache.hasCustomCover(end.current)) {
            if (!keepsOwn || !coverCache.hasCustomCover(end.target)) {
                coverCache.getCustomCoverFile(end.current).inputStream().use {
                    coverCache.setCustomCoverToCache(new, it)
                }
            }
        }
        val isChanged = updateManga.awaitAll(
            listOfNotNull(
                MangaUpdate(end.current) { favoriteAt = null }.takeIf { leaves },
                MangaUpdate(end.target) {
                    favoriteAt = Instant.fromEpochMilliseconds(end.favoriteAt)
                    if (takesSettings) {
                        chapterFlags = end.chapterFlags
                        viewerFlags = end.viewerFlags
                    }
                    end.notes?.takeIf { !keepsOwn || new?.notes.isNullOrBlank() }?.let { notes = it }
                },
            ),
        )
        if (!isChanged) return false
        if (old != null && new != null) {
            if (takesSettings) lockedFilter.copy(old, new)
            if (withTracking) autoTracking.onMigrated(old, new)
        }
        if (end.replace) readingLog.merge(listOf(end.current), end.target)
        return true
    }
}
