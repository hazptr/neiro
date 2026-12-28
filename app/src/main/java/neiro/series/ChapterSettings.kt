package neiro.series

import neiro.chapters.LockedFilterPreferences
import neiro.preview.ChapterLanguagePreferences
import neiro.story.ChapterOrderPreferences
import neiro.thumbnails.ChapterThumbnailPreferences
import tachiyomi.domain.manga.model.Manga

/**
 * The chapter settings' "Set as default" for Neiro's own: the thumbnails, the language display, the order,
 * the Locked filter.
 * Before Mihon's own defaults change, which the order goes by.
 */
suspend fun setChapterSettingsAsDefault(manga: Manga, applyToExisting: Boolean) {
    ChapterThumbnailPreferences.instance.setAsDefault(manga, applyToExisting)
    ChapterLanguagePreferences.instance.setAsDefault(manga, applyToExisting)
    ChapterOrderPreferences.instance.setAsDefault(manga, applyToExisting)
    LockedFilterPreferences.instance.setAsDefault(manga, applyToExisting)
}

/** The chapter settings' Reset for Neiro's own: the title follows the defaults and hides no language. */
fun resetChapterSettings(manga: Manga) {
    ChapterThumbnailPreferences.instance.reset(manga)
    ChapterLanguagePreferences.instance.reset(manga)
    ChapterOrderPreferences.instance.reset(manga)
    LockedFilterPreferences.instance.reset(manga)
}
