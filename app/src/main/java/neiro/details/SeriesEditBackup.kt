package neiro.details

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import tachiyomi.domain.manga.model.Manga

/**
 * What the user changed of the series in a backup, [BackupManga.neiroEdits] (field 9700): beside Mihon's fields, which
 * hold what the sources say, so that Mihon restores those.
 */
object SeriesEditBackup {

    /** Sets each of [backups]' edits, [mangas] being the series they were made from, in the same order. */
    suspend fun fill(edits: SeriesEditStore, mangas: List<Manga>, backups: List<BackupManga>) {
        val encoded = edits.encoded(mangas.map { it.id })
        mangas.zip(backups).forEach { (manga, backup) -> backup.neiroEdits = encoded[manga.id] }
    }

    /** Adds the edits of [backups] to their series, which are in the database by now; what was edited here stays. */
    suspend fun restore(edits: SeriesEditStore, backups: List<BackupManga>) {
        backups.forEach { backup -> backup.neiroEdits?.let { edits.restore(backup.source, backup.url, it) } }
    }
}
