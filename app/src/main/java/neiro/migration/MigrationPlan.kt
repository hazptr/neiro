package neiro.migration

import neiro.downloads.ChapterIdentity
import neiro.downloads.NotOnSourcePlan
import neiro.downloads.Outcome
import tachiyomi.domain.chapter.model.Chapter

/**
 * Where a migration puts each download of the old entry: onto the new entry's chapter that is exactly the same
 * ([merges], old chapter to new), or onto a row of its own on the new entry ([rows]). Nothing stays behind.
 * [onDownloaded]: the rows whose exact chapter has a download already, old chapter to new; that download may be this
 * one, from an earlier run.
 */
internal class MigrationPlan(
    val merges: Map<Chapter, Chapter>,
    val rows: List<Chapter>,
    val onDownloaded: Map<Chapter, Chapter> = emptyMap(),
) {

    companion object {
        /**
         * The plan for the old entry's downloads [old] (in its list order) and the new entry's listed chapters
         * [targets], of which [targetDownloaded] (ids) have a download: a download whose exact chapter
         * ([ChapterIdentity.pairs], one candidate on either side) has no download merges onto it, every other one is
         * a row. [oldLanguage] and [targetLanguage]: the sources' languages, for chapters that name none.
         */
        fun of(
            old: List<Chapter>,
            targets: List<Chapter>,
            targetDownloaded: Set<Long>,
            oldLanguage: String?,
            targetLanguage: String?,
        ): MigrationPlan {
            val (onDownloaded, merges) = ChapterIdentity.pairs(old, targets, oldLanguage, targetLanguage)
                .entries.partition { it.value.id in targetDownloaded }
                .let { (on, free) -> on.associate { it.toPair() } to free.associate { it.toPair() } }
            return MigrationPlan(merges, old.filter { it !in merges }, onDownloaded)
        }

        /**
         * The source order a row for [row], one of the old entry's [old] downloads (in its list order), takes among
         * the new entry's [targets]: next to the chapter nearest to it by number ([NotOnSourcePlan.keptOrder]); without
         * a number, that of the nearest numbered download above it in the old list, else below it; else last.
         */
        fun rowOrder(row: Chapter, old: List<Chapter>, targets: List<Chapter>): Long {
            NotOnSourcePlan.keptOrder(row, targets)?.let { return it }
            val index = old.indexOf(row)
            val above = old.subList(0, index.coerceAtLeast(0)).asReversed()
            val below = old.subList((index + 1).coerceAtMost(old.size), old.size)
            return (above + below).firstNotNullOfOrNull { NotOnSourcePlan.keptOrder(it, targets) }
                ?: ((targets.maxOfOrNull { it.sourceOrder } ?: -1) + 1)
        }
    }
}

/**
 * What [MoveDownloadsToTarget.moveDownloads] did with the old entry's downloads: its [plan], and the URL each old
 * chapter takes when it comes as a row ([rowUrls], by old chapter id; a merge whose name was taken comes as one too), and
 * where each one's file is now ([outcomes], by old chapter id; null: it never left).
 */
internal class MovedDownloads(
    val plan: MigrationPlan,
    val rowUrls: Map<Long, String>,
    val outcomes: Map<Long, Outcome?>,
) {

    /**
     * The chapter of the new entry's [targetChapters] (read after the move) each old chapter became, by old chapter id:
     * its row when it came as one, else the chapter it merges onto, whether its file got there or not ([outcomes]).
     */
    fun became(targetChapters: List<Chapter>): Map<Long, Chapter> {
        val byUrl = targetChapters.associateBy { it.url }
        return (plan.rows + plan.merges.keys).mapNotNull { old ->
            val chapter = rowUrls[old.id]?.let(byUrl::get) ?: plan.merges[old] ?: return@mapNotNull null
            old.id to chapter
        }.toMap()
    }
}
