package neiro.chapters

import androidx.compose.runtime.Immutable
import neiro.preview.ChapterLanguage
import neiro.preview.ChapterLanguageDisplay
import neiro.preview.ChapterLanguageFilter
import neiro.uploads.ChapterUploads
import tachiyomi.core.common.preference.TriState

/** A part of the chapter sheet, in the order the full sheet shows them. */
enum class ChapterSheetSection {
    GROUPS,
    SHOW,
    LANGUAGES,
    SORT,
    DISPLAY,
    ;

    companion object {
        /** The full sheet. */
        val all: Set<ChapterSheetSection> = entries.toSet()
    }
}

/** How a Show chip draws a filter's [TriState]. */
enum class ShowChipState {
    /** The filter is off. */
    OFF,

    /** Only the matching chapters show. */
    ONLY,

    /** The matching chapters are hidden. */
    HIDE,
    ;

    companion object {
        fun of(state: TriState): ShowChipState = when (state) {
            TriState.DISABLED -> OFF
            TriState.ENABLED_IS -> ONLY
            TriState.ENABLED_NOT -> HIDE
        }
    }
}

/**
 * The groups row's summary: the title's uploads [mode], how many of its [total] groups are [shown], and the [only] one
 * shown when a single group of several is.
 */
@Immutable
data class GroupsSummary(val mode: ChapterUploads.Mode, val shown: Int, val total: Int, val only: String? = null) {

    /** The count part of the row: [some] when groups are hidden, [all] when none are, null without groups. */
    inline fun <T> count(all: (total: Int) -> T, some: (shown: Int, total: Int) -> T): T? = when {
        total == 0 -> null
        shown < total -> some(shown, total)
        else -> all(total)
    }

    companion object {
        /** The summary of [available] groups, those in [excluded] hidden. */
        fun of(mode: ChapterUploads.Mode, available: Set<String>, excluded: Set<String>): GroupsSummary {
            val shown = available.filter { it !in excluded }
            return GroupsSummary(
                mode,
                shown = shown.size,
                total = available.size,
                only = shown.singleOrNull().takeIf { available.size > 1 },
            )
        }
    }
}

/**
 * Everything the chapter sheet shows for one title.
 *
 * @property downloadedLocked whether the app's downloaded-only mode holds [downloaded] on Only.
 * @property languages the title's languages and their labels ([ChapterLanguageFilter.labels]).
 * @property hiddenLanguages the keys of the hidden languages.
 * @property groupRows the title's groups in the list's order ([sortGroupRows]); null until known.
 * @property hiddenGroups Mihon's excluded scanlators of the title.
 * @property groupsOwnChoice whether the title has its own uploads mode or group order.
 * @property sorting one of Mihon's `Manga.CHAPTER_SORTING_*` modes.
 * @property displayMode one of Mihon's `Manga.CHAPTER_DISPLAY_*` modes.
 */
@Immutable
data class ChapterSheetState(
    val unread: TriState,
    val downloaded: TriState,
    val downloadedLocked: Boolean,
    val bookmarked: TriState,
    val languages: List<Pair<ChapterLanguage, String>>,
    val hiddenLanguages: Set<String>,
    val groups: GroupsSummary,
    val groupRows: List<String>?,
    val hiddenGroups: Set<String>,
    val groupsOwnChoice: Boolean,
    val sorting: Long,
    val sortDescending: Boolean,
    val displayMode: Long,
    val languageDisplay: ChapterLanguageDisplay,
    val thumbnails: Boolean,
) {

    /**
     * The filters that hide chapters: each Show filter the title sets, its language filter and its hidden groups, one
     * each. Downloaded-only mode's lock is the app's, not the title's, so it doesn't count.
     */
    val activeCount: Int
        get() = listOf(
            unread != TriState.DISABLED,
            !downloadedLocked && downloaded != TriState.DISABLED,
            bookmarked != TriState.DISABLED,
            languagesFiltered,
            groups.shown < groups.total,
        ).count { it }

    /** Whether some of the title's languages are hidden. */
    val languagesFiltered: Boolean
        get() = languages.any { (language) -> language.key in hiddenLanguages }

    /** Whether the Languages section applies ([ChapterLanguageFilter.offered]). */
    val languagesOffered: Boolean
        get() = ChapterLanguageFilter.offered(languages.map { it.first }, hiddenLanguages)

    /** Whether the title has groups to choose between. */
    val groupsOffered: Boolean
        get() = groups.total > 1

    val onePerChapter: Boolean
        get() = groups.mode == ChapterUploads.Mode.ONE_PER_CHAPTER

    /** The [requested] sections that apply to the title, in the sheet's order. */
    fun sections(requested: Set<ChapterSheetSection>): List<ChapterSheetSection> =
        ChapterSheetSection.entries.filter { section ->
            section in requested && (section != ChapterSheetSection.LANGUAGES || languagesOffered)
        }
}

/**
 * What the chapter sheet's controls do. Each applies at once.
 *
 * @property onLanguagesHidden sets the hidden languages' keys.
 * @property onGroupsHidden sets the hidden groups (Mihon's excluded scanlators).
 * @property onGroupOrder sets the title's group order, most preferred first.
 * @property onGroupsUseDefaults drops the title's own uploads mode and group order.
 * @property onSort selects a sort mode, ascending; the current mode flips its direction.
 * @property onSetAsDefault makes the title's settings the default, also for library titles when asked.
 */
@Immutable
class ChapterSheetActions(
    val onUnread: (TriState) -> Unit,
    val onDownloaded: (TriState) -> Unit,
    val onBookmarked: (TriState) -> Unit,
    val onLanguagesHidden: (Set<String>) -> Unit,
    val onOnePerChapter: (Boolean) -> Unit,
    val onGroupsHidden: (Set<String>) -> Unit,
    val onGroupOrder: (List<String>) -> Unit,
    val onGroupsUseDefaults: () -> Unit,
    val onSort: (Long) -> Unit,
    val onDisplayMode: (Long) -> Unit,
    val onLanguageDisplay: (ChapterLanguageDisplay) -> Unit,
    val onThumbnails: (Boolean) -> Unit,
    val onReset: () -> Unit,
    val onSetAsDefault: (applyToExisting: Boolean) -> Unit,
)

/** Whether a sheet of [sections] is a single section's: sized to its content, with that section's title. */
fun isSingleSection(sections: Set<ChapterSheetSection>): Boolean = sections.size == 1

/**
 * The hidden keys after a long press on [target] among [all]: only [target] shows, or, when it already was the only one
 * shown, all do. Hidden keys outside [all] stay hidden.
 */
fun <K> solo(all: Collection<K>, hidden: Set<K>, target: K): Set<K> {
    val others = all.filterTo(HashSet()) { it != target }
    val soloed = target !in hidden && others.all { it in hidden }
    return if (soloed) hidden - all.toSet() else hidden - target + others
}

/** [groups] by [ranking] (a title's or the preferred order), then by first upload in the [siteOrder], then by name. */
fun sortGroupRows(groups: Collection<String>, ranking: List<String>, siteOrder: Map<String, Int>): List<String> =
    groups.sortedWith(
        compareBy<String> { ChapterUploads.preferenceRank(listOf(it), ranking) }
            .thenBy { siteOrder[it] ?: Int.MAX_VALUE }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it },
    )
