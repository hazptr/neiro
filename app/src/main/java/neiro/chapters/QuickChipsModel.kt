package neiro.chapters

import androidx.compose.runtime.Immutable

/** A chip of the row above the series page's chapter list. */
enum class QuickChip(val id: String) {
    GROUPS("groups"),
    SORT("sort"),
    UNREAD("unread"),
    LANGUAGE("language"),
    DOWNLOADED("downloaded"),
    BOOKMARKED("bookmarked"),
    ;

    /** The chapter sheet section the chip opens, for the chips that open one. */
    val section: ChapterSheetSection?
        get() = when (this) {
            GROUPS -> ChapterSheetSection.GROUPS
            SORT -> ChapterSheetSection.SORT
            LANGUAGE -> ChapterSheetSection.LANGUAGES
            UNREAD, DOWNLOADED, BOOKMARKED -> null
        }
}

/** The quick chips in the user's [order], and which of them are [enabled]. App-wide. */
@Immutable
data class QuickChipChoice(val order: List<QuickChip>, val enabled: Set<QuickChip>) {

    /** The enabled chips, in order. */
    val shown: List<QuickChip>
        get() = order.filter { it in enabled }

    /** The preference value: every chip's id in order, those switched off prefixed with [OFF]. */
    fun encode(): String = order.joinToString(",") { if (it in enabled) it.id else OFF + it.id }

    fun withEnabled(chip: QuickChip, on: Boolean): QuickChipChoice =
        copy(enabled = if (on) enabled + chip else enabled - chip)

    fun withOrder(order: List<QuickChip>): QuickChipChoice = copy(order = order)

    /** The chips this [state]'s title shows: Groups and Language only where their sections apply. */
    fun chipsFor(state: ChapterSheetState): List<QuickChip> = shown.filter { chip ->
        when (chip) {
            QuickChip.GROUPS -> state.groupsOffered
            QuickChip.LANGUAGE -> state.languagesOffered
            else -> true
        }
    }

    companion object {
        private const val OFF = "-"

        val DEFAULT = QuickChipChoice(
            order = QuickChip.entries,
            enabled = setOf(QuickChip.GROUPS, QuickChip.SORT, QuickChip.UNREAD, QuickChip.LANGUAGE),
        )

        /** Reads [encode]'s value; unknown ids drop, chips the value doesn't name follow, off. Empty is [DEFAULT]. */
        fun decode(value: String): QuickChipChoice {
            if (value.isEmpty()) return DEFAULT
            val order = mutableListOf<QuickChip>()
            val enabled = mutableSetOf<QuickChip>()
            value.split(",").forEach { item ->
                val id = item.removePrefix(OFF)
                val chip = QuickChip.entries.firstOrNull { it.id == id } ?: return@forEach
                if (chip in order) return@forEach
                order += chip
                if (id == item) enabled += chip
            }
            return QuickChipChoice(order + QuickChip.entries.filter { it !in order }, enabled)
        }
    }
}

/** What the Groups chip says. */
sealed interface GroupsChipLabel {
    /** No group is hidden. */
    data object All : GroupsChipLabel

    /** Only [group] shows, of several. */
    data class Only(val group: String) : GroupsChipLabel

    /** [shown] of [total] groups show. */
    data class Some(val shown: Int, val total: Int) : GroupsChipLabel

    companion object {
        fun of(groups: GroupsSummary): GroupsChipLabel = when {
            groups.shown >= groups.total -> All
            groups.only != null -> Only(groups.only)
            else -> Some(groups.shown, groups.total)
        }
    }
}

/** The Language chip's names: the shown languages while some are hidden, empty when none is (or none shows). */
fun ChapterSheetState.shownLanguageLabels(): List<String> {
    if (!languagesFiltered) return emptyList()
    return languages.filter { (language) -> language.key !in hiddenLanguages }.map { it.second }
}

/** The chip the "show only one" tour step points at: Groups, or Language where Groups isn't shown. */
fun soloTourChip(chips: List<QuickChip>): QuickChip? = when {
    QuickChip.GROUPS in chips -> QuickChip.GROUPS
    QuickChip.LANGUAGE in chips -> QuickChip.LANGUAGE
    else -> null
}
