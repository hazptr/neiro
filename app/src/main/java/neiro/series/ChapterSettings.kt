package neiro.series

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import neiro.chapters.LockedFilterPreferences
import neiro.preview.ChapterLanguagePreferences
import neiro.story.ChapterOrderPreferences
import neiro.thumbnails.ChapterThumbnailPreferences
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository

/** The chapter settings of a series that are Neiro's own: the chapter sheet sets them, and Mihon's two buttons for all. */
@Inject
class ChapterSettings(
    internal val thumbnails: ChapterThumbnailPreferences,
    internal val languages: ChapterLanguagePreferences,
    internal val order: ChapterOrderPreferences,
    internal val locked: LockedFilterPreferences,
    internal val uploads: ChapterUploadsPreferences,
    private val mangas: MangaRepository,
    @AppCoroutineScope private val appScope: CoroutineScope,
) {
    /**
     * "Set as default": the thumbnails, the language display, the order, the Locked filter. Before Mihon's own defaults
     * change, which the order goes by.
     */
    suspend fun setAsDefault(manga: Manga, applyToExisting: Boolean) {
        thumbnails.setAsDefault(manga, applyToExisting)
        languages.setAsDefault(manga, applyToExisting)
        order.setAsDefault(manga, applyToExisting)
        locked.setAsDefault(manga, applyToExisting)
    }

    /** Reset: [manga] follows the defaults and hides no language. */
    fun reset(manga: Manga) {
        thumbnails.reset(manga)
        languages.reset(manga)
        order.reset(manga)
        locked.reset(manga)
    }

    /** All of [manga]'s Show filters off, Mihon's too. */
    internal fun clearFilters(manga: Manga) {
        locked.set(manga, TriState.DISABLED)
        appScope.launch { mangas.clearFilters(manga) }
    }
}

/** All of [manga]'s Show filters that are Mihon's off at once: Mihon's setters each write the flags they were given. */
internal suspend fun MangaRepository.clearFilters(manga: Manga) {
    val filters = Manga.CHAPTER_UNREAD_MASK or Manga.CHAPTER_DOWNLOADED_MASK or Manga.CHAPTER_BOOKMARKED_MASK
    val _ = update(MangaUpdate(manga.id) { chapterFlags = manga.chapterFlags and filters.inv() })
}
