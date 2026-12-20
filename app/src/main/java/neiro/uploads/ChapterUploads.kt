package neiro.uploads

import tachiyomi.domain.chapter.model.Chapter

/**
 * Which uploads of a chapter the chapter list keeps, when a site lists several (other groups, re-uploads).
 * Matches groups by name, case-insensitive. Pure: the settings come in as arguments.
 */
object ChapterUploads {

    enum class Mode {
        /** Every upload the source lists. */
        ALL_UPLOADS,

        /** One upload per chapter number: the most preferred group's, else the first in the site's order. */
        ONE_PER_CHAPTER,
    }

    /** Mihon's name for "no scanlator" in a title's excluded scanlators. */
    const val UNKNOWN = ""

    fun normalized(group: String): String = group.trim().lowercase()

    /** The groups [chapter] credits, as the source lists them. */
    fun groupsOf(chapter: Chapter): List<String> = chapter.scanlators

    /** [chapter]'s groups as Mihon's scanlator filter knows them: [UNKNOWN] for a chapter that credits none. */
    fun filterGroupsOf(chapter: Chapter): List<String> = chapter.scanlators.ifEmpty { listOf(UNKNOWN) }

    /** Whether Mihon's scanlator filter hides [chapter]: every one of its groups is in [excluded]. */
    fun isExcluded(chapter: Chapter, excluded: Set<String>): Boolean =
        excluded.isNotEmpty() && filterGroupsOf(chapter).all { it in excluded }

    /**
     * The groups of [chapters] that [blocked] names and Neiro hasn't excluded before ([alreadySeeded]), each as the
     * source spells it, so a group the user lets back in stays in. Mihon then hides an upload once all its groups are
     * excluded.
     */
    fun groupsToSeed(
        chapters: List<Chapter>,
        blocked: Collection<String>,
        alreadySeeded: Set<String>,
    ): Set<String> {
        if (blocked.isEmpty()) return emptySet()
        val names = blocked.mapTo(HashSet(), ::normalized)
        return chapters.asSequence()
            .flatMap { groupsOf(it) }
            .filterTo(HashSet()) { it !in alreadySeeded && normalized(it) in names }
    }

    /** [groups] trimmed, without blanks, each once ignoring case, in order. */
    fun distinctGroups(groups: Iterable<String>): List<String> = groups
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy(::normalized)

    /**
     * A title's group order seeded from its downloaded chapters [downloaded]: their groups, the one with the most
     * chapters first (a joint credit counts for each of its groups; ties in list order), then [preferred]'s other
     * groups. Empty when nothing downloaded credits a group and [preferred] is empty.
     */
    fun orderFromDownloads(downloaded: List<Chapter>, preferred: List<String>): List<String> {
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        downloaded.sortedBy { it.sourceOrder }.forEach { chapter ->
            distinctGroups(groupsOf(chapter)).forEach { group ->
                val key = normalized(group)
                counts[key] = (counts[key]?.first ?: group) to ((counts[key]?.second ?: 0) + 1)
            }
        }
        val fromDownloads = counts.values.sortedByDescending { it.second }.map { it.first }
        return distinctGroups(fromDownloads + preferred)
    }

    /**
     * 0 for an upload by the first of [preferred], and so on; [preferred]'s size when none of its groups is. A joint
     * upload ranks by its most preferred group.
     */
    fun preferenceRank(groups: List<String>, preferred: List<String>): Int {
        val names = groups.mapTo(HashSet(), ::normalized)
        return preferred.indexOfFirst { normalized(it) in names }.takeIf { it >= 0 } ?: preferred.size
    }

    /**
     * One upload per chapter number, in [items]' order: the one by the most [preferred] group, else the
     * first in the site's order (`sourceOrder`), a chapter the source still lists before one it no longer does
     * ([notOnSource]); chapter [keepId] (being opened) always wins its number. Chapters without a recognised number
     * are each their own chapter and always kept.
     */
    fun <T> onePerChapter(
        items: List<T>,
        chapterOf: (T) -> Chapter,
        preferred: List<String>,
        groupsOf: (Chapter) -> List<String> = ::filterGroupsOf,
        keepId: Long? = null,
        notOnSource: (Chapter) -> Boolean = { false },
    ): List<T> {
        val kept = items.withIndex()
            .filter { chapterOf(it.value).isRecognizedNumber }
            .groupBy { chapterOf(it.value).chapterNumber }
            .values
            .mapTo(HashSet()) { same ->
                same.firstOrNull { chapterOf(it.value).id == keepId }?.index
                    ?: same.minWith(
                        compareBy<IndexedValue<T>> { preferenceRank(groupsOf(chapterOf(it.value)), preferred) }
                            .thenBy { notOnSource(chapterOf(it.value)) }
                            .thenBy { chapterOf(it.value).sourceOrder },
                    ).index
            }
        return items.filterIndexed { index, item -> !chapterOf(item).isRecognizedNumber || index in kept }
    }
}
