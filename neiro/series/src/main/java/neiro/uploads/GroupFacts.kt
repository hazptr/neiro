package neiro.uploads

import androidx.compose.runtime.Immutable
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.preview.ChapterLanguageFilter
import tachiyomi.domain.chapter.model.Chapter
import kotlin.math.floor

/**
 * What a series' groups have of it: every upload but those in hidden languages, so also what hiding a group costs.
 *
 * @property coverage by the groups' [ChapterUploads.normalized] names.
 * @property siteOrder where each group is first in the site's order.
 */
@Immutable
class GroupFacts private constructor(
    /** The series' chapters, lowest number first, each with its uploads ([SameChapter.cells]). */
    private val cells: List<List<Chapter>>,
    val coverage: Map<String, GroupCoverage>,
    val siteOrder: Map<String, Int>,
) {
    private val single: Set<Long> = cells.mapNotNullTo(HashSet()) { it.singleOrNull()?.id }
    private val floors: Set<Int> = cells.mapNotNullTo(HashSet()) { cell ->
        cell.first().takeIf { it.isRecognizedNumber }?.let { floor(it.chapterNumber).toInt() }
    }

    /** Whether nobody else has the chapter whose upload [id] is. */
    fun isOnly(id: Long): Boolean = id in single

    /** Whether a group has a chapter numbered [number], or a part of it. */
    fun has(number: Int): Boolean = number in floors

    /** The chapters only groups in [excluded] have, lowest number first. */
    fun hidden(excluded: Set<String>): List<List<Chapter>> =
        if (excluded.isEmpty()) emptyList() else cells.filter { isHidden(it, excluded) }

    /** What the groups have together, with those in [excluded] hidden; [number] writes a chapter's. */
    fun together(excluded: Set<String>, number: (Double) -> String): Together {
        val hidden = cells.indices.filter { isHidden(cells[it], excluded) }
        return Together(
            chapters = cells.size - hidden.size,
            missing = GroupCoverage.ranges((1..(floors.maxOrNull() ?: 0)).filterNot(::has)),
            hidden = GroupCoverage.ranges(hidden.filter { cells[it].first().isRecognizedNumber }) {
                number(cells[it].first().chapterNumber)
            },
        )
    }

    private fun isHidden(cell: List<Chapter>, excluded: Set<String>) =
        cell.all { ChapterUploads.isExcluded(it, excluded) }

    /** How many [chapters] show, and the numbers of the [missing] and the [hidden] ones, as "67, 68". */
    @Immutable
    data class Together(val chapters: Int, val missing: String, val hidden: String)

    companion object {
        /** From all of [chapters] but those in the [hidden] languages. */
        fun of(chapters: List<Chapter>, hidden: Set<String>, kept: (Chapter) -> Boolean = { false }): GroupFacts {
            val cells = SameChapter.cells(ChapterLanguageFilter.shown(chapters, hidden, keepId = null) { it }, kept)
            val places = HashMap<String, MutableList<Int>>()
            cells.forEachIndexed { index, cell ->
                cell.flatMapTo(HashSet()) { ChapterUploads.filterGroupsOf(it).map(ChapterUploads::normalized) }
                    .forEach { places.getOrPut(it, ::ArrayList).add(index) }
            }
            return GroupFacts(
                cells = cells,
                coverage = places.mapValues { GroupCoverage(it.value, cells.size) },
                siteOrder = chapters.sortedBy { it.sourceOrder }
                    .flatMap(ChapterUploads::filterGroupsOf)
                    .distinct()
                    .withIndex()
                    .associate { it.value to it.index },
            )
        }

        /** How many of [chapters] credit each group, by its [ChapterUploads.normalized] name. */
        fun credits(chapters: Sequence<Chapter>): Map<String, Int> =
            chapters.flatMap { chapter -> ChapterUploads.filterGroupsOf(chapter).map(ChapterUploads::normalized) }
                .groupingBy { it }
                .eachCount()
    }
}
