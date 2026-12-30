package neiro.uploads

import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/** Excludes, per title, blocked groups the first time the title lists them. */
object ChapterUploadsSeeder {

    suspend fun seed(manga: Manga, chapters: List<Chapter>) {
        try {
            val preferences = ChapterUploadsPreferences.instance
            val blocked = preferences.blockedGroups.get()
            if (blocked.isEmpty()) return
            val seeded = preferences.seeded(manga)
            val toSeed = ChapterUploads.groupsToSeed(chapters, blocked, seeded.get())
            if (toSeed.isEmpty()) return
            val repository = SeriesLists.graph.mangaRepository
            repository.setExcludedScanlators(manga.id, repository.getExcludedScanlators(manga.id) + toSeed)
            preferences.setSeeded(manga, seeded.get() + toSeed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The chapter list must still update when this fails
            logcat(LogPriority.ERROR, e)
        }
    }
}
