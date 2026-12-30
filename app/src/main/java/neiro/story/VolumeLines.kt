package neiro.story

import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.preview.knownNumber

/** The volumes a series' chapters are in, by the chapter's id, as lines over the first chapter of each. */
internal class VolumeLines private constructor(private val volumes: Map<Long, String?>) {

    /** The line over [item] in the middle of its volume, null where it is in none. */
    fun over(item: ChapterList, readAbove: Boolean): StoryLine? =
        (item as? ChapterList.Item)?.takeIf { volumes[it.id] != null }?.let { line(it, readAbove) }

    private fun line(item: ChapterList.Item, readAbove: Boolean?) =
        StoryLine.Volume(volumes[item.id], item.chapter.read, readAbove)

    /** [gaps] of the chapters as [ordered], with a line where each volume begins: after a gap, on what follows it. */
    fun addTo(gaps: Map<Any, List<StoryLine>>, ordered: List<ChapterList>): Map<Any, List<StoryLine>> {
        val lines = HashMap(gaps)
        var last: ChapterList.Item? = null
        var under: Any = StoryList.LEAD
        ordered.forEach { row ->
            when (row) {
                is ChapterList.MissingCount -> under = row.id

                is ChapterList.Item -> {
                    if (volumes[row.id] != last?.let { volumes[it.id] }) {
                        val gap = lines[under].orEmpty()
                        lines[under] = gap + line(row, if (gap.isEmpty()) last?.chapter?.read else row.chapter.read)
                    }
                    last = row
                    under = row.id
                }
            }
        }
        return lines
    }

    companion object {
        /**
         * Null where the source gives none or a single one, or where they change so often that the lines would crowd
         * out the chapters. A chapter without one that stands between two of the same volume is in that.
         */
        fun of(ordered: List<ChapterList>): VolumeLines? {
            val items = ordered.filterIsInstance<ChapterList.Item>()
            val volumes = items.mapTo(ArrayList()) { knownNumber(it.chapter.volume) }
            var last = -1
            volumes.indices.forEach { i ->
                val volume = volumes[i] ?: return@forEach
                if (last >= 0 && volumes[last] == volume) volumes.fill(volume, last + 1, i)
                last = i
            }
            val changes = volumes.zipWithNext().count { (a, b) -> a != b }
            if (changes == 0 || (changes + 1) * 2 > items.size) return null
            return VolumeLines(items.indices.associate { items[it].id to volumes[it] })
        }

        private fun MutableList<String?>.fill(volume: String, from: Int, to: Int) =
            (from until to).forEach { this[it] = volume }
    }
}
