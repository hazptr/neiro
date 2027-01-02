package neiro.uploads

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import neiro.library.SeriesKey
import tachiyomi.domain.manga.model.Manga

/** The picks in backups: written with the chapters, restored after their series. */
object UploadPickBackup {

    /** Sets each of [backups]' picks, [mangas] being the series they were made from, in the same order. */
    fun fill(mangas: List<Manga>, backups: List<BackupManga>) {
        val preferences = ChapterUploadsPreferences.instance
        mangas.zip(backups) { manga, backup -> backup.neiroUploadPicks = preferences.picks(manga).get() }
    }

    /** Adds the picks of [backups] to their series, which are in the database by now; a series' own win. */
    fun restore(backups: List<BackupManga>) {
        val preferences = ChapterUploadsPreferences.instance
        backups.filter { it.neiroUploadPicks.isNotEmpty() }.forEach { backup ->
            val preference = preferences.picks(SeriesKey(backup.source, backup.url))
            preference.set(UploadPicks.merged(preference.get(), backup.neiroUploadPicks))
        }
    }
}
