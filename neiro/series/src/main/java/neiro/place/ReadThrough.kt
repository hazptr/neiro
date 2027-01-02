package neiro.place

import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.live.isLocked
import neiro.uploads.ChapterListFilter
import neiro.uploads.SameChapter
import neiro.uploads.SeriesChapters
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Instant

/** What a series is read through: the chapters it has [shown], in reading order, and what the user did in [all] of them. */
internal class ReadThrough(
    val shown: List<Chapter>,
    val all: List<Chapter>,
    /** Newest first. */
    val marks: List<ReadMark>,
    val now: Instant,
    /** The ids of those the user has though they are locked: downloaded, or a page of them turned. */
    val held: Set<Long>,
    /** The listed uploads of a chapter, itself among them. One the user picked stands for itself alone: it is waited for. */
    val uploads: (Chapter) -> List<Chapter>,
) {
    private fun isLocked(chapter: Chapter) = !chapter.read && chapter.isLocked(now, held)

    /** What to read for each of [shown]: another upload where it is locked, null if that is locked in every one. */
    private val readable: List<Chapter?> by lazy {
        if (shown.none(::isLocked)) return@lazy shown
        val open = shown.mapNotNullTo(HashSet()) { chapter -> chapter.id.takeUnless { isLocked(chapter) } }
        val instead = HashMap<Long, Chapter>()
        SameChapter.cells(all).forEach { cell ->
            val other = cell.firstOrNull { it.read } ?: cell.firstOrNull { it.id in open } ?: return@forEach
            cell.forEach { instead[it.id] = other }
        }
        shown.map { if (isLocked(it)) instead[it.id] else it }
    }

    /** What can be read from [from] on, one of [shown], up to the first locked chapter. */
    fun upToLock(from: Chapter): List<Chapter> = readable.asSequence()
        .drop(shown.indexOfFirst { it.id == from.id })
        .takeWhile { it != null }
        .filterNotNull()
        .toList()

    /** The unread chapters of [upToLock], each once. */
    fun unreadFrom(from: Chapter): List<Chapter> = upToLock(from).filter { !it.read }.distinctBy(::numberOrId)

    /** The lock of [chapter], until the first of its uploads opens. */
    fun lockOf(chapter: Chapter): Lock = Lock(
        (shown.filter { !it.read && numberOrId(it) == numberOrId(chapter) } + uploads(chapter))
            .mapNotNull { (it.contentAccess as? ContentAccess.Scheduled)?.unlockAt }
            .filter { it > now }
            .minOrNull(),
    )

    /** The [marks] with their chapters. */
    val opened: List<Pair<ReadMark, Chapter>> by lazy {
        val chapters = all.associateBy { it.id }
        marks.mapNotNull { mark -> chapters[mark.chapterId]?.let { mark to it } }
    }

    companion object {
        /** Of [facts] as they are at [now]. */
        fun of(facts: StandFacts, now: Instant): ReadThrough {
            val settings = facts.settings
            val counted = ChapterListFilter.counted(facts.listed, settings)
            val held = facts.downloaded + facts.marks.filter { it.moved }.map { it.chapterId }
            // The upload last read in, or the one picked for its chapter since
            val last = facts.marks.firstOrNull()
            val picked = last?.let { ChapterListFilter.picked(counted, settings, it.chapterId) }
            val keepId = picked?.id ?: last?.chapterId
            val shown = ChapterListFilter
                .readThrough(counted, settings, keepId) { !it.read && it.isLocked(now, held) }
                .sortedWith(SeriesChapters.readingOrder(facts.manga, facts.listed))
            val marks = if (last == null || picked == null || picked.id == last.chapterId) {
                facts.marks
            } else {
                val isBegun = last.moved || facts.all.any { it.id == last.chapterId && it.lastPageRead > 0 }
                listOf(last.copy(chapterId = picked.id, moved = isBegun)) + facts.marks.drop(1)
            }
            val uploads by lazy { ChapterListFilter.uploads(counted, settings, keepId) }
            return ReadThrough(shown, facts.all, marks, now, held) { uploads[it.id] ?: listOf(it) }
        }
    }
}

/** Uploads of a chapter count once. */
fun numberOrId(chapter: Chapter): Any = if (chapter.isRecognizedNumber) chapter.chapterNumber else "id ${chapter.id}"
