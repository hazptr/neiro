package neiro.story

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.place.SeriesStand
import neiro.uploads.ChapterUploads
import neiro.uploads.GroupFacts
import tachiyomi.domain.chapter.model.Chapter
import kotlin.math.floor

/** A line between the chapters: where some aren't listed, or where a volume begins. */
@Immutable
internal sealed interface StoryLine {
    /** Nobody has the [count] chapters from the [first] number on, null where that can't be told. */
    data class Missing(val first: Int?, val count: Int) : StoryLine

    /** Only hidden groups have these [chapters], one after another and by the same [groups]. */
    data class Hidden(val chapters: List<Chapter>, val groups: List<String>) : StoryLine

    /**
     * The chapters from here on are in the volume with this [number], or in none. The line passes from [readAbove],
     * null for nothing above, to [read].
     */
    data class Volume(val number: String?, val read: Boolean, val readAbove: Boolean?) : StoryLine
}

/**
 * The chapters as the page lists them. From your place they are in reading order and those before it are [folded] into
 * one row; else as the series sorts them. Only the page reads this order: selecting, marking and downloading go by the
 * series' own.
 */
@Immutable
internal class StoryList private constructor(
    /** What is listed now: without the folded ones while the fold is closed. */
    val items: List<ChapterList>,
    /** All of them, the folded ones too. */
    val ordered: List<ChapterList>,
    /** The chapters before your place, open or not. */
    val folded: List<Chapter>,
    /** How many rows the fold takes when open. */
    val rows: Int,
    /** The chapter reading goes on with; null when none is left. */
    val here: Long?,
    private val lines: Map<Any, List<StoryLine>>,
    private val volumes: VolumeLines?,
) {
    private val foldedKeys = folded.mapTo(HashSet<Any?>()) { "chapter-${it.id}" }

    /** Where the chapter reading goes on with is among those listed; null when it isn't. */
    val placeIndex: Int? =
        items.indexOfFirst { it is ChapterList.Item && it.id == here }.takeIf { here != null && it >= 0 }

    private val above = HashMap<Long, Boolean>()
    private val below = HashMap<Long, Boolean>()

    /** The lines before the first row; under the fold only the volume that goes on there. */
    val lead: List<StoryLine> = if (folded.isEmpty()) {
        lines[LEAD].orEmpty()
    } else {
        listOfNotNull(volumes?.over(items.first(), readAbove = folded.last().read))
    }

    /** Whether the line starts in [lead]: a volume that is the first of all has none. */
    val isLed: Boolean = lead.any { it !is StoryLine.Volume || it.readAbove != null }

    /** Whether the line is thick where the last row ends. */
    val endsRead: Boolean
        get() = (items.lastOrNull() as? ChapterList.Item)?.let { it.chapter.read && after(it.id).isEmpty() } ?: false

    /** Whether volumes stand over their chapters. */
    val hasVolumes: Boolean get() = volumes != null

    init {
        val first = items.firstOrNull() as? ChapterList.Item
        if (first != null && (folded.isNotEmpty() || isLed)) {
            above[first.id] = if (isLed) first.chapter.read else folded.last().read
        }
        items.forEachIndexed { i, item ->
            val next = items.getOrNull(i + 1)
            val after = if (item is ChapterList.Item) after(item.id) else emptyList()
            if (item is ChapterList.Item && after.isNotEmpty()) {
                val passes = next is ChapterList.Item && after.first() is StoryLine.Volume
                below[item.id] = if (passes) next.chapter.read else item.chapter.read
                (next as? ChapterList.Item)?.let { above[it.id] = it.chapter.read }
            } else if (item is ChapterList.Item && next is ChapterList.Item) {
                below[item.id] = next.chapter.read
                above[next.id] = item.chapter.read
            } else if (item is ChapterList.Item && next != null) {
                below[item.id] = item.chapter.read
            } else if (next is ChapterList.Item) {
                above[next.id] = next.chapter.read
            }
        }
    }

    /** Whether what is listed right above the chapter with [id] is read, its own state at a gap; null for nothing. */
    fun readAbove(id: Long): Boolean? = above[id]

    fun readBelow(id: Long): Boolean? = below[id]

    /** What stands under the row of the chapter with [id]. */
    fun after(id: Long): List<StoryLine> = lines[id].orEmpty()

    /** Whether the row [key] left the page when reading went on: a chapter folded now. */
    fun isLeftBehind(key: Any?): Boolean = when {
        items.size == ordered.size -> false
        else -> key in foldedKeys
    }

    /** With only the first [count] of those before your place, and what follows them. */
    fun cutTo(count: Int): List<ChapterList> {
        val left = rows - count
        if (left <= 0 || items.size != ordered.size) return items
        return object : AbstractList<ChapterList>() {
            override val size get() = items.size - left
            override fun get(index: Int) = items[if (index < count) index else index + left]
        }
    }

    fun at(missing: ChapterList.MissingCount): List<StoryLine> = lines[missing.id].orEmpty()

    /** [facts] tell why a chapter isn't listed: only [hidden] groups have it, or nobody has. */
    @Immutable
    class Sources(val facts: GroupFacts, val hidden: Set<String>)

    companion object {
        /** Where the lines over the first row are. */
        const val LEAD = "lead"

        /**
         * [listed] as the series sorts it, newest first when [descending]; the series stands at [stand]. [byNumber]
         * when that order goes by the chapters' numbers. With nothing left to read there is no place to go [fromPlace]. Without [sources] every gap is chapters nobody has.
         */
        fun of(
            listed: List<ChapterList>,
            descending: Boolean,
            stand: SeriesStand?,
            fromPlace: Boolean,
            open: Boolean,
            byNumber: Boolean = true,
            sources: Sources? = null,
        ): StoryList {
            val isLeft = stand == null || stand.kind == SeriesStand.Kind.MIDDLE ||
                stand.kind == SeriesStand.Kind.NOT_STARTED
            val turned = fromPlace && isLeft && descending
            val all = if (turned) listed.asReversed() else listed
            val gaps = lines(all, falling = descending && !turned, sources.takeIf { byNumber })
            // Where a filter hides the chapters nothing is missing
            val ordered = all.filterNot { it is ChapterList.MissingCount && gaps[it.id].isNullOrEmpty() }
            val volumes = if (byNumber) VolumeLines.of(ordered) else null
            val lines = volumes?.addTo(gaps, ordered) ?: gaps
            val here = stand?.chapter?.id?.takeIf { isLeft }
            val from = if (fromPlace && isLeft) placeIn(ordered, here) else 0
            val folded = ordered.subList(0, from).mapNotNull { (it as? ChapterList.Item)?.chapter }
            return if (folded.isEmpty()) {
                StoryList(ordered, ordered, emptyList(), 0, here, lines, volumes)
            } else {
                StoryList(
                    if (open) ordered else ordered.subList(from, ordered.size),
                    ordered,
                    folded,
                    from,
                    here,
                    lines,
                    volumes,
                )
            }
        }

        private fun placeIn(ordered: List<ChapterList>, here: Long?): Int {
            val at = ordered.indexOfFirst { it is ChapterList.Item && it.id == here }
            if (at >= 0) return at
            // Filtered out: at the first of those left to read
            return ordered.indexOfFirst { it is ChapterList.Item && !it.chapter.read }.coerceAtLeast(0)
        }

        /** The lines at each gap by its id, after each chapter by its id, and those before the first at [LEAD]. */
        private fun lines(all: List<ChapterList>, falling: Boolean, sources: Sources?): Map<Any, List<StoryLine>> {
            val lines = HashMap<Any, List<StoryLine>>()
            val unlisted = sources?.run { facts.hidden(hidden) }.orEmpty()
                .filterTo(ArrayList()) { it.first().isRecognizedNumber }

            /** Where those start in the rising [unlisted] whose number is [from] on, or [isAfter] it. */
            fun startOf(from: Double, isAfter: Boolean): Int = unlisted.binarySearch {
                val number = it.first().chapterNumber
                if (number < from || (isAfter && number == from)) -1 else 1
            }.inv()

            /** What isn't listed between two chapters, [before] and [after] in the list. */
            fun between(before: ChapterList?, after: ChapterList?, gap: ChapterList.MissingCount?): List<StoryLine> {
                val low = ((if (falling) after else before) as? ChapterList.Item)?.chapter
                val high = ((if (falling) before else after) as? ChapterList.Item)?.chapter
                val from = low?.chapterNumber ?: Double.NEGATIVE_INFINITY
                val to = high?.chapterNumber ?: Double.POSITIVE_INFINITY
                val entries = ArrayList<Pair<Double, StoryLine>>()
                if (from < to) {
                    val here = unlisted.subList(startOf(from, isAfter = true), startOf(to, isAfter = false))
                    here.mapTo(entries) { cell ->
                        val groups = ChapterUploads.distinctGroups(cell.flatMap { it.scanlators })
                        cell.first().chapterNumber to StoryLine.Hidden(listOf(cell.first()), groups)
                    }
                    here.clear()
                }
                if (gap != null) {
                    val end = high?.let { floor(it.chapterNumber).toInt() }
                    if (sources == null || end == null) {
                        entries += from to StoryLine.Missing(end?.minus(gap.count), gap.count)
                    } else {
                        (end - gap.count until end).filterNot(sources.facts::has)
                            .mapTo(entries) { it.toDouble() to StoryLine.Missing(it, 1) }
                    }
                }
                val joined = join(entries.sortedBy { it.first }.map { it.second })
                return if (falling) joined.asReversed() else joined
            }

            all.forEachIndexed { i, item ->
                val next = all.getOrNull(i + 1)
                if (item is ChapterList.MissingCount) {
                    lines[item.id] = between(all.getOrNull(i - 1), next, item)
                } else if (item is ChapterList.Item && next !is ChapterList.MissingCount) {
                    if (i == 0) between(null, item, null).let { if (it.isNotEmpty()) lines[LEAD] = it }
                    between(item, next, null).let { if (it.isNotEmpty()) lines[item.id] = it }
                } else if (i == 0 && item is ChapterList.Item) {
                    between(null, item, null).let { if (it.isNotEmpty()) lines[LEAD] = it }
                }
            }
            return lines
        }

        /** [lines], rising, with those next to each other that say the same as one. */
        private fun join(lines: List<StoryLine>): List<StoryLine> {
            val joined = ArrayList<StoryLine>()
            lines.forEach { line ->
                val last = joined.lastOrNull()
                if (last is StoryLine.Missing && line is StoryLine.Missing && last.first != null &&
                    line.first == last.first + last.count
                ) {
                    joined[joined.lastIndex] = last.copy(count = last.count + line.count)
                } else if (last is StoryLine.Hidden && line is StoryLine.Hidden && last.groups == line.groups) {
                    joined[joined.lastIndex] = last.copy(chapters = last.chapters + line.chapters)
                } else {
                    joined += line
                }
            }
            return joined
        }
    }
}
