package neiro.uploads

import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.downloads.ChapterIdentity
import tachiyomi.domain.chapter.model.Chapter

/**
 * Which uploads of a series are the same chapter, so that One per chapter can show one of them. When in doubt they are
 * not: a chapter without another copy is never folded away. Pure.
 */
object SameChapter {

    /**
     * [chapters] by chapter, each with its uploads in the given order: numbered ones first, lowest number first, then
     * each one without a number by itself. [kept]: a download its source no longer lists.
     */
    fun cells(chapters: List<Chapter>, kept: (Chapter) -> Boolean = { false }): List<List<Chapter>> {
        val (numbered, others) = chapters.partition { it.isRecognizedNumber }
        val byNumber = numbered.groupBy { it.chapterNumber }.entries.sortedBy { it.key }.map { it.value }
        val marks = HashMap<Long, Marks>()
        val uploaders = HashMap<Pair<List<String>, String?>, Uploader>()
        byNumber.filter { it.size > 1 }.forEach { same ->
            // Names and volumes that are equal tell nothing apart
            val alike = same.all { it.name == same.first().name && it.volume == same.first().volume }
            same.forEach { chapter ->
                val uploader = uploaders.getOrPut(chapter.scanlators to chapter.language) {
                    Uploader(ChapterIdentity.groupKeys(chapter), ChapterIdentity.languageOf(chapter, null))
                }
                marks[chapter.id] = if (alike) Marks(uploader) else Marks.of(chapter, uploader)
            }
        }
        val restarts = byNumber.any { same -> same.size > 1 && restarts(same, marks) }
        val startOver = startOver(byNumber, marks, kept)
        return byNumber.flatMap { same ->
            if (same.size == 1) listOf(same) else split(same, marks, restarts, startOver, kept)
        } + others.map(::listOf)
    }

    private fun split(
        same: List<Chapter>,
        marks: Map<Long, Marks>,
        restarts: Boolean,
        startOver: Set<Uploader>,
        kept: (Chapter) -> Boolean,
    ): List<List<Chapter>> = same
        .groupBy { marks.getValue(it.id).let { mark -> mark.part to mark.extra } }.values
        // With volumes that start over, an upload that names none could be any volume's
        .flatMap { alike(it, joinUnknown = !restarts) { chapter -> marks.getValue(chapter.id).volume } }
        .flatMap { alike(it, joinUnknown = true) { chapter -> marks.getValue(chapter.id).nameNumber } }
        .flatMap { uploads ->
            // One group's two uploads are two chapters when their names differ or its numbers start over, else a new
            // upload of the same one. Nothing tells which of two chapters the other groups' uploads are
            val apart = uploads.filterNot(kept).groupBy { marks.getValue(it.id).uploader }
                .filter { (uploader, own) ->
                    own.size > 1 && (uploader in startOver || own.distinctBy { it.name }.size > 1)
                }
                .values.flatten().toSet()
            apart.map(::listOf) + listOfNotNull((uploads - apart).ifEmpty { null })
        }

    /** The groups that have the first of their numbers in [byNumber], lowest first, more than once: a second season. */
    private fun startOver(
        byNumber: List<List<Chapter>>,
        marks: Map<Long, Marks>,
        kept: (Chapter) -> Boolean,
    ): Set<Uploader> {
        if (marks.isEmpty()) return emptySet()
        val started = HashSet<Pair<List<String>, String?>>()
        return byNumber.flatMapTo(HashSet()) { same ->
            same.filterNot(kept).groupBy { it.scanlators to it.language }
                .filter { (uploader, own) -> started.add(uploader) && own.size > 1 }
                .values.map { marks.getValue(it.first().id).uploader }
        }
    }

    /** [uploads] by [value]; those without one join the others when there is a single value and [joinUnknown]. */
    private fun <T : Any> alike(
        uploads: List<Chapter>,
        joinUnknown: Boolean,
        value: (Chapter) -> T?,
    ): List<List<Chapter>> {
        val groups = uploads.groupBy(value)
        val known = groups.keys.count { it != null }
        return if (known == 0 || (known == 1 && joinUnknown)) listOf(uploads) else groups.values.toList()
    }

    /** Whether a group has the number of [same] in two volumes. */
    private fun restarts(same: List<Chapter>, marks: Map<Long, Marks>): Boolean = same
        .map { marks.getValue(it.id) }
        .filter { it.volume != null }
        .groupBy { it.uploader }
        .values.any { uploads -> uploads.distinctBy { it.volume }.size > 1 }

    /** An upload's [groups] as a whole, and its [language]. */
    private data class Uploader(val groups: Set<String>, val language: String?)

    private class Marks(
        val uploader: Uploader,
        val volume: String? = null,
        /** The number after a chapter word in the name. */
        val nameNumber: Double? = null,
        val part: String? = null,
        val extra: Boolean = false,
    ) {
        companion object {
            fun of(chapter: Chapter, uploader: Uploader): Marks {
                val name = chapter.name.lowercase()
                // The app numbers parts 5a, 5b when the source gives no number
                val part = if (chapter.chapterNumber % 1.0 != 0.0) null else PART.findIn(name, PART_HINTS)
                return Marks(
                    uploader = uploader,
                    volume = ChapterIdentity.volumeOf(chapter),
                    nameNumber = NUMBER.find(name)?.groupValues?.get(1)?.toDoubleOrNull(),
                    part = part?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { ROMAN[it] ?: it },
                    extra = EXTRA.findIn(name, EXTRA_HINTS) != null,
                )
            }
        }
    }

    /** The first match in [name], which has none without one of [hints]: much faster over a whole library. */
    private fun Regex.findIn(name: String, hints: List<String>): MatchResult? =
        if (hints.any { it in name }) find(name) else null

    private const val EXTRAS = "extra|omake|special|bonus|side ?story"
    private val NUMBER = Regex("(?<!\\p{L})(?:${ChapterIdentity.CHAPTER_WORDS})\\.?\\s*(\\d+(?:\\.\\d+)?)")
    private val PART = Regex("(?<!\\p{L})(?:part|pt)\\.?\\s*(\\d+|i{1,3}|iv|v)(?![\\p{L}\\d])|\\((\\d+)/\\d+\\)")
    private val EXTRA =
        Regex(
            "(?<!\\p{L})(?:$EXTRAS)\\s*(?:${ChapterIdentity.CHAPTER_WORDS})?\\.?\\s*\\d|\\d\\s*[-:(]?\\s*(?:$EXTRAS)\\)?\\s*(?:$|[-:])",
        )
    private val PART_HINTS = listOf("part", "pt", "(")
    private val EXTRA_HINTS = listOf("extra", "omake", "special", "bonus", "story")
    private val ROMAN = mapOf("i" to "1", "ii" to "2", "iii" to "3", "iv" to "4", "v" to "5")
}
