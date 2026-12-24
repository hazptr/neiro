package neiro.chapters

import androidx.compose.runtime.Immutable

/** A chip of the row above the series page's chapter list. */
enum class QuickChip(val id: String) {
    UNREAD("unread"),
    LANGUAGE("language"),
    DOWNLOADED("downloaded"),
    BOOKMARKED("bookmarked"),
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

    /** The chips this [state]'s title shows: Language only where there are several. */
    fun chipsFor(state: ChapterSheetState): List<QuickChip> =
        shown.filter { it != QuickChip.LANGUAGE || state.languagesOffered }

    companion object {
        private const val OFF = "-"

        val DEFAULT = QuickChipChoice(
            order = QuickChip.entries,
            // The page over the chapters has the rest
            enabled = setOf(QuickChip.LANGUAGE),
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

/** The Language chip's names: the shown languages while some are hidden, empty when none is (or none shows). */
fun ChapterSheetState.shownLanguageLabels(): List<String> {
    if (!languagesFiltered) return emptyList()
    return languages.filter { (language) -> language.key !in hiddenLanguages }.map { it.second }
}
