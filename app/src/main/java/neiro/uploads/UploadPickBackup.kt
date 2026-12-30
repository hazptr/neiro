package neiro.uploads

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import neiro.library.SeriesKey
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.manga.model.Manga

/**
 * Stores [picked] for the chapter of [manga] that has the uploads [cell] (null: automatic again). A chapter read or
 * bookmarked in any upload is so in the picked one.
 */
suspend fun UploadPicks.set(manga: Manga, cell: List<Chapter>, picked: Chapter?) {
    val preference = ChapterUploadsPreferences.instance.picks(manga)
    preference.set(with(preference.get(), cell, picked))
    if (picked == null) return
    val isRead = !picked.read && cell.any { it.read }
    val isBookmarked = !picked.bookmark && cell.any { it.bookmark }
    if (!isRead && !isBookmarked) return
    ShownUploads.graph.chapterRepository.updateAll(
        listOf(
            ChapterUpdate(picked.id) {
                if (isRead) read = true
                if (isBookmarked) bookmark = true
            },
        ),
    )
}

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
