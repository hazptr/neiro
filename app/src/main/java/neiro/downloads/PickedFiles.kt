package neiro.downloads

import neiro.library.SeriesKey
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/**
 * What the user picked in the list of downloads: [files] of [folder], named as they were listed in the row of [manga], or
 * with null in that of no series, each with the chapter it was shown as. [isAll]: he picked the row, not files of it.
 *
 * It says what he wants, not whose the files are: what becomes of them asks [ChapterFiles.taken].
 */
class PickedFiles(
    val folder: FolderRef,
    val manga: Manga?,
    val files: Map<String, Chapter?>,
    val isAll: Boolean,
) {
    internal val wanted: Wanted
        get() {
            val series = manga?.let(SeriesKey::of)
            return if (isAll) Wanted.All(series, files.keys) else Wanted.Picked(series, files.keys)
        }
}
