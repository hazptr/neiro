package neiro.downloads

import neiro.live.isSold
import neiro.uploads.isReadable
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Clock

/** Chapters their source won't give yet are never put in the download queue. */
object LockedChapters {

    /**
     * [chapters] without the locked ones. A lock that is only in a chapter's name keeps it from being downloaded along
     * with others or by itself, but not when it alone was [asked] for: it may be one the user has bought.
     */
    fun without(chapters: List<Chapter>, asked: Boolean = false): List<Chapter> {
        val now = Clock.System.now()
        return chapters.filter { if (asked) it.isReadable(now) else !it.isSold(now) }
    }
}
