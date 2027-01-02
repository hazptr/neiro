package neiro.place

import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.live.isLocked
import neiro.uploads.ChapterListFilter
import neiro.uploads.SameChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.chapter.service.getChapterSort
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
    /** The uploads that are shown instead of a chapter that is locked, once they are open. */
    private val others: (Chapter) -> List<Chapter>,
) {
    val locks by lazy { Locks.of(shown, all, now, held) }

    /** The lock of [chapter], until the first of its uploads opens. */
    fun lockOf(chapter: Chapter): Lock = Lock(
        (shown.filter { !it.read && numberOrId(it) == numberOrId(chapter) } + others(chapter))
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
            val shown = ChapterListFilter
                .readThrough(counted, settings, keepId = picked?.id ?: last?.chapterId) {
                    !it.read && it.isLocked(now, held)
                }
                .sortedWith(getChapterSort(facts.manga, facts.listed, sortDescending = false))
            val marks = if (last == null || picked == null || picked.id == last.chapterId) {
                facts.marks
            } else {
                val isBegun = last.moved || facts.all.any { it.id == last.chapterId && it.lastPageRead > 0 }
                listOf(last.copy(chapterId = picked.id, moved = isBegun)) + facts.marks.drop(1)
            }
            return ReadThrough(shown, facts.all, marks, now, held) { chapter ->
                // One the user picked is waited for
                if (ChapterListFilter.picked(counted, settings, chapter.id) != null) {
                    emptyList()
                } else {
                    ChapterListFilter.others(counted, settings, chapter.id)
                }
            }
        }
    }
}

/** What of the [shown] chapters can be read: those in [instead] are locked, and have the open upload to read, if any. */
internal class Locks private constructor(private val shown: List<Chapter>, private val instead: Map<Long, Chapter?>) {

    /** The [shown] chapters from [from] on, up to the first unread one that is locked in every upload. */
    fun upToLock(from: Chapter): List<Chapter> = shown.asSequence()
        .dropWhile { it.id != from.id }
        .takeWhile { it.id !in instead || instead[it.id] != null }
        .toList()

    /** Those of [upToLock] in the upload that can be read. */
    fun openUpTo(from: Chapter): List<Chapter> = upToLock(from).map { instead[it.id] ?: it }

    /** The unread chapters of [upToLock], each once and in an open upload. */
    fun openFrom(from: Chapter): List<Chapter> = upToLock(from)
        .filter { !it.read }
        .map { instead[it.id] ?: it }
        // Another upload of it was read
        .filter { !it.read }
        .distinctBy(::numberOrId)

    companion object {
        fun of(shown: List<Chapter>, all: List<Chapter>, now: Instant, held: Set<Long>): Locks {
            val locked = shown.filter { !it.read && it.isLocked(now, held) }.mapTo(HashSet()) { it.id }
            if (locked.isEmpty()) return Locks(shown, emptyMap())
            val open = shown.mapNotNullTo(HashSet()) { chapter -> chapter.id.takeIf { it !in locked } }
            val instead = HashMap<Long, Chapter?>()
            SameChapter.cells(all).forEach { cell ->
                val other = cell.firstOrNull { it.read } ?: cell.firstOrNull { it.id in open }
                cell.forEach { if (it.id in locked) instead[it.id] = other }
            }
            return Locks(shown, instead)
        }
    }
}

/** Uploads of a chapter count once. */
fun numberOrId(chapter: Chapter): Any = if (chapter.isRecognizedNumber) chapter.chapterNumber else "id ${chapter.id}"
