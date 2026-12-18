package neiro.migration

import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter

/** What a downloaded chapter of the old entry has on the new entry's side. */
enum class MoveStatus { MATCHED, AMBIGUOUS, OTHER_GROUP, TARGET_DOWNLOADED, NO_MATCH }

/**
 * One downloaded chapter of the old entry ([old]) and the new entry's chapter it would go to ([target], null when
 * there is none). Only [checked] rows move. [ambiguous]: the same group has several uploads of this number and none
 * has the same name, so [target] is only a guess.
 */
data class DownloadMove(
    val old: Chapter,
    val target: Chapter?,
    val sameGroup: Boolean,
    val targetDownloaded: Boolean,
    val checked: Boolean,
    val ambiguous: Boolean = false,
) {
    val status: MoveStatus
        get() = when {
            target == null -> MoveStatus.NO_MATCH
            targetDownloaded -> MoveStatus.TARGET_DOWNLOADED
            !sameGroup -> MoveStatus.OTHER_GROUP
            ambiguous -> MoveStatus.AMBIGUOUS
            else -> MoveStatus.MATCHED
        }
}

/**
 * [groupMapping]: normalised old group to normalised new group, for sources that spell a group differently; the
 * empty string stands for "no group" on either side. [preferredGroups] ranks other-group candidates.
 */
data class MatchOptions(
    val allowAnyGroup: Boolean = false,
    val groupMapping: Map<String, String> = emptyMap(),
    val preferredGroups: List<String> = emptyList(),
)

/** A new-entry group for an [GroupPrompt]: uploads of [covered] of its chapters; [alike]: named like it. */
data class GroupCandidate(val key: String, val name: String?, val covered: Int, val alike: Boolean)

/** The [count] old downloads of group [key] ([name], null for none) and the new entry's groups to match them to. */
data class GroupPrompt(val key: String, val name: String?, val count: Int, val candidates: List<GroupCandidate>)

object DownloadMatcher {

    /** The key for "no group" in a group mapping. */
    const val NO_GROUP = ""

    /** The normalised group of [chapter] ([NO_GROUP] for none), with [mapping] applied when it is an old chapter. */
    fun groupKey(chapter: Chapter, mapping: Map<String, String> = emptyMap()): String {
        val key = ChapterUploads.groupsOf(chapter).firstOrNull()?.let(ChapterUploads::normalized) ?: NO_GROUP
        return mapping[key] ?: key
    }

    /**
     * Same group keys, or the same group where only one side carries a leading language tag ("[en] Alpha" and
     * "Alpha"). Two different tags ("[en] Alpha", "[es] Alpha") are different groups.
     */
    private fun sameGroupKey(old: String, target: String): Boolean {
        if (old == target) return true
        val oldTag = languageTag.find(old)
        val targetTag = languageTag.find(target)
        if ((oldTag == null) == (targetTag == null)) return false
        val oldRest = oldTag?.groupValues?.get(2) ?: old
        val targetRest = targetTag?.groupValues?.get(2) ?: target
        return oldRest == targetRest
    }

    /**
     * "[en] ", "[pt-br] ", "[es-419] ": a bracketed language code (2 letters, optional region) before a group name.
     * Groups: the code, the name.
     */
    private val languageTag = Regex("^\\[([a-z]{2}(?:[-_](?:[a-z]{2}|[0-9]{3}))?)]\\s*(\\S.*)$")

    /** The row for [old] moved to [target], as the user picked it: checked unless that would replace a download. */
    fun row(old: Chapter, target: Chapter?, targetDownloaded: Set<Long>, mapping: Map<String, String>): DownloadMove {
        val downloaded = target != null && target.id in targetDownloaded
        return DownloadMove(
            old = old,
            target = target,
            sameGroup = target != null && sameGroup(old, target, mapping),
            targetDownloaded = downloaded,
            checked = target != null && !downloaded,
        )
    }

    /**
     * One row per chapter of [old], in its order; [targets] are in site order. Each new chapter is the target of at
     * most one row. Same-group matches are taken first: one with the same name, else the only upload of that number
     * (skipping ones already downloaded when another is free); several uploads and no name match leave every row
     * drawing from them [DownloadMove.ambiguous], as do uploads in several languages ("[en] Alpha", "[es] Alpha") for
     * an untagged group. Rows left over get another group's upload of the same chapter (not
     * downloaded, then the same name, then preferred groups, then site order). Checked by default: an unambiguous same-group match, or any match with
     * [MatchOptions.allowAnyGroup], whose target isn't downloaded.
     */
    fun plan(
        old: List<Chapter>,
        targets: List<Chapter>,
        targetDownloaded: Set<Long>,
        options: MatchOptions,
    ): List<DownloadMove> {
        val claimed = HashSet<Long>()
        val rows = arrayOfNulls<DownloadMove>(old.size)
        val notDownloadedFirst = compareBy<Chapter> { if (it.id in targetDownloaded) 1 else 0 }

        fun take(index: Int, target: Chapter, ambiguous: Boolean = false) {
            claimed += target.id
            val row = row(old[index], target, targetDownloaded, options.groupMapping)
            rows[index] = row.copy(
                checked = row.checked && !ambiguous && (row.sameGroup || options.allowAnyGroup),
                ambiguous = ambiguous,
            )
        }

        val index = ChapterIndex(targets)

        fun candidates(chapter: Chapter) = index.sameChapter(chapter).filter { it.id !in claimed }

        fun sameGroupCandidates(chapter: Chapter) =
            candidates(chapter).filter { sameGroup(chapter, it, options.groupMapping) }

        // Not downloaded first, then the group spelled the same (no language tag added)
        fun sameGroupOrder(chapter: Chapter): Comparator<Chapter> {
            val key = groupKey(chapter, options.groupMapping)
            return notDownloadedFirst.thenBy { if (groupKey(it) == key) 0 else 1 }
        }

        // An untagged group matching uploads in several languages can't tell which one it was
        val severalLanguages = BooleanArray(old.size) { index ->
            val key = groupKey(old[index], options.groupMapping)
            val candidates = sameGroupCandidates(old[index])
            languageTag.find(key) == null &&
                candidates.none { groupKey(it) == key } &&
                candidates.mapNotNullTo(HashSet()) { languageTag.find(groupKey(it))?.groupValues?.get(1) }.size > 1
        }

        // Same group, same name first, so per-volume numbering and re-uploads pair up by name
        old.forEachIndexed { index, chapter ->
            if (severalLanguages[index]) return@forEachIndexed
            val name = normalizedName(chapter.name)
            sameGroupCandidates(chapter)
                .filter { normalizedName(it.name) == name }
                .minWithOrNull(sameGroupOrder(chapter))
                ?.let { take(index, it) }
        }
        // Decided before any is claimed, so every row sharing several uploads is flagged, not just the first
        val ambiguous = BooleanArray(old.size) { index ->
            severalLanguages[index] || (rows[index] == null && sameGroupCandidates(old[index]).size > 1)
        }
        old.forEachIndexed { index, chapter ->
            if (rows[index] != null) return@forEachIndexed
            val pick = sameGroupCandidates(chapter).minWithOrNull(sameGroupOrder(chapter)) ?: return@forEachIndexed
            take(index, pick, ambiguous = ambiguous[index])
        }
        old.forEachIndexed { index, chapter ->
            if (rows[index] != null) return@forEachIndexed
            val name = normalizedName(chapter.name)
            val pick = candidates(chapter).minWithOrNull(
                notDownloadedFirst
                    .thenBy { if (normalizedName(it.name) == name) 0 else 1 }
                    .thenBy { ChapterUploads.preferenceRank(ChapterUploads.groupsOf(it), options.preferredGroups) },
            )
            if (pick != null) take(index, pick) else rows[index] = row(chapter, null, targetDownloaded, emptyMap())
        }
        return rows.map { it!! }
    }

    /**
     * The old downloads' groups that no download of finds a same-group upload for on the new entry, as [groupChoice]
     * gives them. Groups [mapping] already maps are left out.
     */
    fun unmatchedGroups(
        old: List<Chapter>,
        targets: List<Chapter>,
        mapping: Map<String, String>,
        oldSourceName: String,
    ): List<GroupPrompt> {
        val index = ChapterIndex(targets)
        return old.groupBy { groupKey(it) }
            .filter { (key, chapters) ->
                key !in mapping &&
                    chapters.none { chapter -> index.sameChapter(chapter).any { sameGroup(chapter, it, mapping) } }
            }
            .keys
            .mapNotNull { groupChoice(it, old, targets, oldSourceName) }
    }

    /**
     * The old downloads of group [key] (unmapped) with the new entry's groups that have uploads of their chapters, best
     * guess first: a group named like [oldSourceName] or the old group (an official source's chapters credit no group,
     * an aggregator credits them to the publisher), then the most chapters covered. Null when none has any.
     */
    fun groupChoice(key: String, old: List<Chapter>, targets: List<Chapter>, oldSourceName: String): GroupPrompt? {
        val chapters = old.filter { groupKey(it) == key }.ifEmpty { return null }
        val names = listOf(lettersOnly(oldSourceName), lettersOnly(key)).filter { it.length >= MIN_ALIKE }
        val candidates = targets.groupBy { groupKey(it) }.mapNotNull { (targetKey, uploads) ->
            val index = ChapterIndex(uploads)
            val covered = chapters.count { index.sameChapter(it).isNotEmpty() }
            if (covered == 0) return@mapNotNull null
            val name = lettersOnly(targetKey)
            val alike = name.length >= MIN_ALIKE && names.any { name in it || it in name }
            GroupCandidate(targetKey, ChapterUploads.groupsOf(uploads.first()).firstOrNull(), covered, alike)
        }.sortedWith(compareByDescending<GroupCandidate> { it.alike }.thenByDescending { it.covered })
        if (candidates.isEmpty()) return null
        return GroupPrompt(key, ChapterUploads.groupsOf(chapters.first()).firstOrNull(), chapters.size, candidates)
    }

    private fun lettersOnly(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /** Shortest name that counts as alike when one contains the other. */
    private const val MIN_ALIKE = 4

    /** [targets] by chapter number and by name, in their order, for [sameChapter] lookups. */
    private class ChapterIndex(targets: List<Chapter>) {
        private val byNumber = targets.filter { it.isRecognizedNumber }.groupBy { it.chapterNumber }
        private val byName = targets.groupBy { normalizedName(it.name) }

        /** The chapters [sameChapter] pairs with [old], in their order. */
        fun sameChapter(old: Chapter): List<Chapter> = if (old.isRecognizedNumber) {
            byNumber[old.chapterNumber]
        } else {
            byName[normalizedName(old.name)]
        }.orEmpty()
    }

    private fun normalizedName(name: String): String = name.trim().lowercase().replace(whitespace, " ")

    /** Same recognised chapter number, or the same normalised name when the old one's number isn't recognised. */
    private fun sameChapter(old: Chapter, target: Chapter): Boolean = if (old.isRecognizedNumber) {
        target.isRecognizedNumber && target.chapterNumber == old.chapterNumber
    } else {
        normalizedName(old.name) == normalizedName(target.name)
    }

    private fun sameGroup(old: Chapter, target: Chapter, mapping: Map<String, String>): Boolean =
        sameGroupKey(groupKey(old, mapping), groupKey(target))

    private val whitespace = Regex("\\s+")
}
