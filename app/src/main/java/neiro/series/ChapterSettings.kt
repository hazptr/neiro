package neiro.series

import neiro.preview.ChapterLanguagePreferences
import neiro.thumbnails.ChapterThumbnailPreferences
import tachiyomi.domain.manga.model.Manga

/** The chapter settings' "Set as default" for Neiro's own: the chapter thumbnails and the language display. */
suspend fun setChapterSettingsAsDefault(manga: Manga, applyToExisting: Boolean) {
    ChapterThumbnailPreferences.instance.setAsDefault(manga, applyToExisting)
    ChapterLanguagePreferences.instance.setAsDefault(manga, applyToExisting)
}

/** The chapter settings' Reset for Neiro's own: the title follows the defaults and hides no language. */
fun resetChapterSettings(manga: Manga) {
    ChapterThumbnailPreferences.instance.reset(manga)
    ChapterLanguagePreferences.instance.reset(manga)
}
