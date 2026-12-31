package neiro.details

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import tachiyomi.domain.manga.model.Manga

/**
 * What the user changed of the series in a backup, [BackupManga.neiroEdits] (field 9700): beside Mihon's fields, which
 * hold what the sources say, so that Mihon restores those. What TachiyomiSY and Komikku can edit too is in their fields
 * as well ([SyEdits]); of a backup of theirs those are what there is.
 */
@Inject
class SeriesEditBackup(
    private val edits: SeriesEditStore,
    private val coverCache: CoverCache,
    private val gone: GoneCovers,
) {

    /** Sets each of [backups]' edits, [mangas] being the series they were made from, in the same order. */
    suspend fun fill(mangas: List<Manga>, backups: List<BackupManga>) {
        val encoded = edits.encoded(mangas.map { it.id })
        mangas.zip(backups).forEach { (manga, backup) ->
            backup.neiroEdits = encoded[manga.id]?.also { SyEdits.write(it, backup) }
        }
    }

    /**
     * Adds the edits of [backups] to their series, which are in the database by now; what was edited here stays, a cover
     * given here too. Covers that were gone are looked for once more.
     */
    suspend fun restore(backups: List<BackupManga>) {
        gone.forgetAll()
        backups.forEach { backup ->
            val encoded = backup.neiroEdits ?: SyEdits.read(backup)?.encoded()
            if (encoded != null) edits.restore(backup.source, backup.url, encoded, coverCache::hasCustomCover)
        }
    }
}
