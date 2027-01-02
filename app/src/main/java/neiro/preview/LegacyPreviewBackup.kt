package neiro.preview

import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupExternalLink
import eu.kanade.tachiyomi.data.backup.models.BackupExtraInfo
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import logcat.LogPriority
import mihon.core.common.MangaOrdinal
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.ContentAccess

/**
 * Backups from before Neiro used Mihon's fields for the tachiyomix 1.7 members carry them as JSON in
 * [BackupManga.neiroPreview] (field 9100). Nothing writes that field any more; restoring reads it into the backup's own
 * fields that are empty, before Mihon restores them.
 */
object LegacyPreviewBackup {

    fun fill(backups: List<BackupManga>) = backups.forEach(::fill)

    fun fill(backup: BackupManga) {
        val raw = backup.neiroPreview ?: return
        val entry = try {
            legacyJson.decodeFromString(LegacyPreviewEntry.serializer(), raw)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't read the stored details of ${backup.url}" }
            return
        }
        entry.manga?.let { backup.fill(it) }
        if (entry.chapters.isNotEmpty()) {
            backup.chapters.forEach { chapter -> entry.chapters[chapter.url]?.let { chapter.fill(it) } }
        }
    }

    private fun BackupManga.fill(meta: LegacyMangaMeta) {
        if (altTitles.isEmpty()) altTitles = meta.altTitles
        if (banner == null) banner = meta.banner
        if (language == null) language = meta.language?.lowercase()
        if (originalLanguage == null) originalLanguage = meta.originalLanguage?.lowercase()
        if (contentRating == null) contentRating = meta.domainContentRating?.code
        if (score == null) {
            meta.domainRating?.let {
                score = it.score
                votes = it.votes
            }
        }
        if (readingMode == null) readingMode = meta.domainReadingMode?.code
        if (externalLinks.isEmpty()) {
            externalLinks = meta.domainLinks.map { BackupExternalLink(it.label, it.url, it.language) }
        }
        if (extraInfo.isEmpty()) extraInfo = meta.domainExtraInfo.map { BackupExtraInfo(it.label, it.value) }
        if (trackers.isEmpty()) trackers = meta.domainTrackers.mapKeys { it.key.key }
        if (views == null && likes == null && followers == null) {
            val stats = meta.domainStats
            views = stats.views
            likes = stats.likes
            followers = stats.followers
        }
    }

    private fun BackupChapter.fill(meta: LegacyChapterMeta) {
        if (volume == null) volume = meta.domainVolume?.toString()
        number = meta.numberOver(number?.let(MangaOrdinal::parse))?.toString()
        scanlators = meta.scanlatorsOver(scanlators)
        if (language == null) language = meta.language?.lowercase()
        if (contentAccess == ContentAccess.Open.code) {
            val access = meta.domainAccess
            contentAccess = access.code
            unlockAt = (access as? ContentAccess.Scheduled)?.unlockAt?.toEpochMilliseconds()
        }
        if (note == null) note = meta.note
        if (thumbnailUrl == null) {
            meta.domainThumbnail?.let {
                thumbnailUrl = it.url
                thumbnailAspectRatio = it.aspectRatio
            }
        }
        if (views == null && likes == null) {
            val stats = meta.domainStats
            views = stats.views
            likes = stats.likes
        }
        if (!hasMusic) hasMusic = meta.hasMusic
    }
}
