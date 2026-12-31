package neiro.details

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import tachiyomi.domain.manga.model.Manga

/**
 * What the user changed of the series in a backup, [BackupManga.neiroEdits] (field 9700): beside Mihon's fields, which
 * hold what the sources say, so that Mihon restores those.
 */
@Inject
class SeriesEditBackup(private val edits: SeriesEditStore, private val coverCache: CoverCache) {

    /** Sets each of [backups]' edits, [mangas] being the series they were made from, in the same order. */
    suspend fun fill(mangas: List<Manga>, backups: List<BackupManga>) {
        val encoded = edits.encoded(mangas.map { it.id })
        mangas.zip(backups).forEach { (manga, backup) -> backup.neiroEdits = encoded[manga.id] }
    }

    /**
     * Adds the edits of [backups] to their series, which are in the database by now; what was edited here stays, a cover
     * given here too.
     */
    suspend fun restore(backups: List<BackupManga>) = backups.forEach { backup ->
        val encoded = backup.neiroEdits
        if (encoded != null) edits.restore(backup.source, backup.url, encoded, coverCache::hasCustomCover)
    }
}
