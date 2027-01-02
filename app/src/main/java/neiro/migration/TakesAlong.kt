package neiro.migration

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import logcat.LogPriority
import neiro.chapters.LockedFilterPreferences
import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.downloads.MigrationEnd
import neiro.library.SeriesKey
import neiro.pill.PillMessage
import neiro.pill.PillMessages
import neiro.readinglog.ReadingLog
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import neiro.track.AutoTracking
import neiro.track.TrackFinder.LeftOut
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.MR
import java.io.IOException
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
    private val context: Context,
    private val messages: PillMessages,
    private val getManga: GetManga,
    private val updateManga: UpdateManga,
    private val coverCache: CoverCache,
    private val readingLog: ReadingLog,
    private val lockedFilter: LockedFilterPreferences,
    private val autoTracking: AutoTracking,
    private val seriesSettings: SeriesSettings,
    private val getTracks: GetTracks,
    private val seriesEdits: SeriesEditStore,
    private val db: NeiroDb,
) {
    /**
     * Makes [end]'s library change, and all the rest with it. The old one [leaves] the library, or stays with the
     * downloads that couldn't go. With [keepsOwn] what the new one has of its own stays: its cover, edited details, notes, links
     * and tracking, and its list and reader settings if it is in the library already. One that isn't in the library gets
     * the old one's edited details and keeps none of an earlier stay. False when the library couldn't be changed. When
     * the new one is gone the old one stays as it is.
     *
     * Call it in the database transaction that writes the marks, categories and links. Nothing in it may wait for what
     * needs the database.
     */
    suspend operator fun invoke(end: MigrationEnd, leaves: Boolean, keepsOwn: Boolean = false): Boolean {
        val old = getManga.await(end.current)
        val new = getManga.await(end.target)
        if (new == null) {
            logcat(LogPriority.WARN) { "${end.target} is gone, so ${end.current} stays" }
            return true
        }
        val takesSettings = !keepsOwn || !new.favorite
        val isChanged = updateManga.awaitAll(
            listOfNotNull(
                MangaUpdate(end.current) { favoriteAt = null }.takeIf { leaves },
                MangaUpdate(end.target) {
                    favoriteAt = Instant.fromEpochMilliseconds(end.favoriteAt)
                    if (takesSettings) {
                        chapterFlags = end.chapterFlags
                        viewerFlags = end.viewerFlags
                    }
                    end.notes?.takeIf { !keepsOwn || new.notes.isBlank() }?.let { notes = it }
                },
            ),
        )
        if (!isChanged) return false
        if (old != null) {
            if (takesSettings) lockedFilter.copy(old, new)
            takeTracking(old, new, keepsOwn)
        }
        if (end.replace) readingLog.merge(listOf(end.current), end.target)
        val takesCover = end.cover && takesCover(end.current, new, keepsOwn)
        if (old != null) seriesEdits.copy(old.id, new.id, wasInLibrary = new.favorite, keepsOwn, takesCover)
        // Last: a file, which no transaction takes back
        if (takesCover) takeCover(end.current, new)
        return true
    }

    /** Whether [new] gets the cover of [old], or the link of one that is still to load, which replaces none. */
    private suspend fun takesCover(old: Long, new: Manga, keepsOwn: Boolean): Boolean {
        val isThere = coverCache.hasCustomCover(new.id)
        if (coverCache.hasCustomCover(old)) return !keepsOwn || (!isThere && !new.hasLink())
        return !isThere && seriesEdits.cover(old) != null && !(keepsOwn && new.hasLink())
    }

    private suspend fun Manga.hasLink() = favorite && seriesEdits.cover(id) != null

    /** One that can't be read or stored holds nothing up, least of all downloads that have moved; it is said. */
    private fun takeCover(old: Long, new: Manga) {
        if (!coverCache.hasCustomCover(old)) return
        try {
            coverCache.getCustomCoverFile(old).inputStream().use { coverCache.setCustomCoverToCache(new, it) }
        } catch (e: IOException) {
            logcat(LogPriority.ERROR, e) { "Couldn't take a cover along" }
            val text = context.stringResource(MR.strings.notification_cover_update_failed)
            messages.messages.trySend(PillMessage(text))
        }
    }

    private suspend fun takeTracking(old: Manga, new: Manga, keepsOwn: Boolean) {
        val from = SeriesKey.of(old)
        val to = SeriesKey.of(new)
        // Kept off a tracker, or private, on either side: so it stays
        var ownLeftOut: String? = null
        var leftOut: String? = null
        seriesSettings.copy(from, to, SeriesSettings.TRACKERS_UNLINKED) { own, its ->
            ownLeftOut = own
            both(own, its).also { leftOut = it }
        }
        // It names links, and a merge has those of both
        seriesSettings.copy(from, to, SeriesSettings.TRACKERS_MATCHED) { own, its ->
            if (keepsOwn) both(own, its) else its ?: own
        }
        // Asked about a tracker for either, he isn't asked again
        seriesSettings.copy(from, to, SeriesSettings.TRACKING_ASKED, ::both)
        seriesSettings.copy(from, to, SeriesSettings.TRACKING_SCORE) { own, its ->
            if (keepsOwn) own ?: its else its ?: own
        }
        val links = getTracks.await(new.id)
        val linked = links.mapTo(HashSet()) { it.trackerId }
        val isLeftOut = LeftOut(leftOut, hasPrivateEntry = links.any { it.private })
        // Not in the database, and gone through at once: a series not in the library yet would be dropped
        db.afterCommit {
            autoTracking.onMigrated(old, new, linked, isLeftOut, LeftOut(ownLeftOut).takeIf { keepsOwn })
        }
    }

    private fun both(own: String?, its: String?): String? {
        return SeriesSettingsImport.union(own, its ?: return own)
    }
}
