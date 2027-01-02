package neiro.uploads

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga

/** The user picks an upload of a chapter. */
@Inject
class PickUpload(
    private val preferences: ChapterUploadsPreferences,
    private val chapters: ChapterRepository,
    @AppCoroutineScope private val scope: CoroutineScope,
) {
    /**
     * Stores [picked] for the chapter of [manga] that has the uploads [cell] (null: automatic again). A chapter read or
     * bookmarked in any upload is so in the picked one.
     */
    suspend operator fun invoke(manga: Manga, cell: List<Chapter>, picked: Chapter?) {
        val preference = preferences.picks(manga)
        preference.set(UploadPicks.with(preference.get(), cell, picked))
        if (picked == null) return
        val isRead = !picked.read && cell.any { it.read }
        val isBookmarked = !picked.bookmark && cell.any { it.bookmark }
        if (!isRead && !isBookmarked) return
        chapters.updateAll(
            listOf(
                ChapterUpdate(picked.id) {
                    if (isRead) read = true
                    if (isBookmarked) bookmark = true
                },
            ),
        )
    }

    /** The same, also once the page is left. */
    fun start(uploads: SeriesUploads, picked: Chapter?) {
        scope.launch { invoke(uploads.manga, uploads.all, picked) }
    }
}
