package neiro.library

import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter

/** Which chapter Continue reading offers. */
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
        val read = all.filter { it.read && it.isRecognizedNumber }.groupBy { it.chapterNumber }
        return rest.firstOrNull { chapter ->
            !chapter.read &&
                !(lastRead && chapter.isRecognizedNumber && chapter.chapterNumber == lastNumber) &&
                // The same number by the same group in the same language is another season's chapter, not another upload
                read[chapter.chapterNumber].orEmpty().none { isOtherUpload(it, chapter) }
        }
    }

    private fun isOtherUpload(a: Chapter, b: Chapter): Boolean = a.language != b.language || groups(a) != groups(b)

    private fun groups(chapter: Chapter): Set<String> =
        ChapterUploads.groupsOf(chapter).mapTo(HashSet(), ChapterUploads::normalized)
}
