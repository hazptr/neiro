package neiro.downloads

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/** How many downloaded chapters of [all] the chapter filters leave out of [shown]. */
fun <T> hiddenDownloads(all: List<T>, shown: List<T>, id: (T) -> Long, isDownloaded: (T) -> Boolean): Int {
    val shownIds = shown.mapTo(HashSet(), id)
    return all.count { isDownloaded(it) && id(it) !in shownIds }
}

/** How many of [manga]'s chapters [leftOut] of what the series page lists, those of its excluded groups, are downloaded. */
fun excludedDownloads(manga: Manga, leftOut: List<Chapter>): Int = NotOnSource.guarded(0) {
    NotOnSource.graph().seriesFiles.downloaded(manga, leftOut).size
}
