package neiro.chapters

import androidx.compose.runtime.Immutable
import dev.icerock.moko.resources.StringResource
import neiro.preview.ChapterLanguage
import neiro.preview.ChapterLanguageDisplay
import neiro.preview.ChapterLanguageFilter
import neiro.story.ChapterWork
import neiro.uploads.ChapterUploads
import neiro.uploads.GroupCoverage
import neiro.uploads.GroupFacts
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR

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

/**
 * The groups row's summary: the title's uploads [mode], how many of its [total] groups are [shown].
 */
@Immutable
data class GroupsSummary(val mode: ChapterUploads.Mode, val shown: Int, val total: Int) {

    companion object {
        /** The summary of [available] groups, those in [excluded] hidden. */
        fun of(mode: ChapterUploads.Mode, available: Set<String>, excluded: Set<String>): GroupsSummary {
            return GroupsSummary(mode, shown = available.count { it !in excluded }, total = available.size)
        }
    }
}

/**
 * Everything the chapter sheet shows for one title.
 *
 * @property downloadedLocked whether the app's downloaded-only mode holds [downloaded] on Only.
 * @property locked the filter of locked chapters, offered when the title [hasLocked] ones or it is on ([lockedOffered]).
 * @property languages the title's languages and their labels ([ChapterLanguageFilter.labels]).
 * @property hiddenLanguages the keys of the hidden languages.
 * @property groupRows the title's groups in the list's order ([sortGroupRows]); null until known.
 * @property hiddenGroups Mihon's excluded scanlators of the title.
 * @property groupsOwnChoice whether the title has its own uploads mode or group order.
 * @property preferred the groups preferred for every title, by normalized name.
 * @property blocked the groups blocked for every title, by normalized name.
 * @property facts what the title's groups have; null until known.
 * @property shows how many of the chapters listed credit each group, by its normalized name.
 * @property usualGroup the group most of them are by ([usualGroup]).
 * @property work what the rest was made from.
 * @property sorting one of Mihon's `Manga.CHAPTER_SORTING_*` modes.
 * @property fromPlace whether the chapters are listed from your place, whatever [sorting] says.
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
    val fromPlace: Boolean,
    val displayMode: Long,
    val languageDisplay: ChapterLanguageDisplay,
    val thumbnails: Boolean,
    val preferred: Set<String> = emptySet(),
    val blocked: Set<String> = emptySet(),
    val facts: GroupFacts? = null,
    val shows: Map<String, Int> = emptyMap(),
    val usualGroup: String? = null,
    val work: ChapterWork? = null,
    val locked: TriState = TriState.DISABLED,
    val hasLocked: Boolean = false,
) {

    /**
     * The filters that hide chapters: each Show filter the title sets and its hidden groups, one each.
     * Downloaded-only mode's lock is the app's, not the title's, so it doesn't count.
     */
    val activeCount: Int
        get() = listOf(
            unread != TriState.DISABLED,
            !downloadedLocked && downloaded != TriState.DISABLED,
            bookmarked != TriState.DISABLED,
            locked != TriState.DISABLED,
            groups.shown < groups.total,
        ).count { it }

    /** What the Show filters leave, "Unread" or "Read" for the opposite. */
    val filterNames: List<StringResource>
        get() = listOfNotNull(
            unread.name(MR.strings.action_filter_unread, MR.strings.label_read_chapters),
            downloaded.name(MR.strings.label_downloaded, MR.strings.neiro_not_downloaded),
            bookmarked.name(MR.strings.action_filter_bookmarked, MR.strings.neiro_not_bookmarked),
            locked.name(MR.strings.preview_locked, MR.strings.neiro_not_locked),
        )

    val lockedOffered: Boolean
        get() = hasLocked || locked != TriState.DISABLED

    /** Those of [languages] that aren't hidden. */
    val shownLanguages: List<Pair<ChapterLanguage, String>>
        get() = languages.filter { (language) -> language.key !in hiddenLanguages }

    /** How many of [languages] are hidden. */
    val languagesHidden: Int
        get() = languages.size - shownLanguages.size

    /** Whether the Languages section applies ([ChapterLanguageFilter.offered]). */
    val languagesOffered: Boolean
        get() = ChapterLanguageFilter.offered(languages.map { it.first }, hiddenLanguages)

    /** Whether the title has groups to choose between. */
    val groupsOffered: Boolean
        get() = groups.total > 1

    val onePerChapter: Boolean
        get() = groups.mode == ChapterUploads.Mode.ONE_PER_CHAPTER

    /** Whether [group] is the only one shown. */
    fun showsOnly(group: String): Boolean =
        group !in hiddenGroups && groupRows.orEmpty().all { it == group || it in hiddenGroups }

    /** The [requested] sections that apply to the title, in the sheet's order. */
    fun sections(requested: Set<ChapterSheetSection>): List<ChapterSheetSection> =
        ChapterSheetSection.entries.filter { section ->
            section in requested && (section != ChapterSheetSection.LANGUAGES || languagesOffered)
        }
}

private fun TriState.name(only: StringResource, not: StringResource): StringResource? = when (this) {
    TriState.DISABLED -> null
    TriState.ENABLED_IS -> only
    TriState.ENABLED_NOT -> not
}

/**
 * What the chapter sheet's controls do. Each applies at once.
 *
 * @property onLanguagesHidden sets the hidden languages' keys.
 * @property onGroupsHidden sets the hidden groups (Mihon's excluded scanlators).
 * @property onGroupOrder sets the title's group order, most preferred first.
 * @property onGroupsUseDefaults drops the title's own uploads mode and group order.
 * @property onGroupsAsDefault makes the title's uploads mode and group order every title's.
 * @property onPrefer puts a group first for every title, or takes it off that list.
 * @property onBlock hides a group in every title, or lets it back in, in this one at once.
 * @property onSort selects a sort mode, ascending; from your place, the current mode as it was.
 * @property onClearFilters turns the Show filters off; languages and groups stay hidden.
 * @property onSetAsDefault makes the title's settings the default, also for library titles when asked.
 */
@Immutable
class ChapterSheetActions(
    val onUnread: (TriState) -> Unit,
    val onDownloaded: (TriState) -> Unit,
    val onBookmarked: (TriState) -> Unit,
    val onLocked: (TriState) -> Unit,
    val onLanguagesHidden: (Set<String>) -> Unit,
    val onOnePerChapter: (Boolean) -> Unit,
    val onGroupsHidden: (Set<String>) -> Unit,
    val onGroupOrder: (List<String>) -> Unit,
    val onGroupsUseDefaults: () -> Unit,
    val onGroupsAsDefault: () -> Unit,
    val onPrefer: (group: String, Boolean) -> Unit,
    val onBlock: (group: String, Boolean) -> Unit,
    val onSort: (Long) -> Unit,
    val onDirection: (descending: Boolean) -> Unit,
    val onFromPlace: () -> Unit,
    val onDisplayMode: (Long) -> Unit,
    val onLanguageDisplay: (ChapterLanguageDisplay) -> Unit,
    val onThumbnails: (Boolean) -> Unit,
    val onClearFilters: () -> Unit,
    val onReset: () -> Unit,
    val onSetAsDefault: (applyToExisting: Boolean) -> Unit,
)

typealias ChapterSheetModel = Pair<ChapterSheetState, ChapterSheetActions>

/** The hidden keys when only [target] of [all] shows. Hidden keys outside [all] stay hidden. */
fun <K> only(all: Collection<K>, hidden: Set<K>, target: K): Set<K> = hidden - target + all.filter { it != target }

/**
 * The hidden keys after a long press on [target] among [all]: only [target] shows, or, when it already was the only one
 * shown, all do. Hidden keys outside [all] stay hidden.
 */
fun <K> solo(all: Collection<K>, hidden: Set<K>, target: K): Set<K> {
    val only = only(all, hidden, target)
    return if (only == hidden) hidden - all.toSet() else only
}

/**
 * Which of [groups] most listed chapters are by, [shows] counting them; null for a single group, and in All uploads,
 * where every row names its own.
 */
fun usualGroup(mode: ChapterUploads.Mode, groups: Set<String>, shows: Map<String, Int>): String? =
    if (mode != ChapterUploads.Mode.ONE_PER_CHAPTER || groups.size < 2) {
        null
    } else {
        groups.maxByOrNull { shows[ChapterUploads.normalized(it)] ?: 0 }
    }

/**
 * [groups] by [ranking] (a title's or the preferred order), then the one with the most chapters ([coverage]) first, then
 * by first upload in the [siteOrder], then by name.
 */
fun sortGroupRows(
    groups: Collection<String>,
    ranking: List<String>,
    siteOrder: Map<String, Int>,
    coverage: Map<String, GroupCoverage> = emptyMap(),
): List<String> =
    groups.sortedWith(
        compareBy<String> { ChapterUploads.preferenceRank(listOf(it), ranking) }
            .thenByDescending { coverage[ChapterUploads.normalized(it)]?.chapters ?: 0 }
            .thenBy { siteOrder[it] ?: Int.MAX_VALUE }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it },
    )
