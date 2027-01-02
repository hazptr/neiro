package neiro.library

import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.uploads.SameChapter
import tachiyomi.domain.chapter.model.Chapter

/** Which chapter a series goes on with. */
internal object ContinueChapter {

    /**
     * The first unread chapter of [shown] (the series' listed chapters in reading order) from the one read last
     * ([lastId], number [lastNumber]) on: that one while it isn't finished, else a later one. Null when there is none:
     * the series is read to its end. Another upload of a chapter read in [all] (every upload) doesn't count as unread.
     * When the last one isn't listed any more, its number gives the place.
     */
    fun of(shown: List<Chapter>, all: List<Chapter>, lastId: Long, lastNumber: Double): Chapter? {
        val index = shown.indexOfFirst { it.id == lastId }
        val rest = when {
            index >= 0 -> shown.drop(index)
            lastNumber >= 0 -> shown.filter { it.isRecognizedNumber && it.chapterNumber > lastNumber }
            else -> return null
        }
        val lastRead = all.firstOrNull { it.id == lastId }?.read == true
        val read = HashSet<Long>()
        SameChapter.cells(all).forEach { cell -> if (cell.any { it.read }) cell.mapTo(read) { it.id } }
        return rest.firstOrNull { chapter ->
            !chapter.read &&
                chapter.id !in read &&
                !(lastRead && chapter.isRecognizedNumber && chapter.chapterNumber == lastNumber)
        }
    }
}
