package neiro.filters

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The value of one filter in a saved search, found again by its type and names rather than its position, which
 * changes whenever the source adds or reorders filters.
 */
@Serializable
sealed interface SavedFilter {
    /**
     * Names of the groups the filter is in, outermost first, then the filter's own name.
     */
    val path: List<String>

    /**
     * Which of the filters with this type and [path] it is, counting from 0.
     */
    val occurrence: Int

    @Serializable
    @SerialName("checkbox")
    data class CheckBox(
        override val path: List<String>,
        override val occurrence: Int = 0,
        val value: Boolean,
    ) : SavedFilter

    /**
     * [value] is one of the `Filter.TriState` state constants.
     */
    @Serializable
    @SerialName("tristate")
    data class TriState(
        override val path: List<String>,
        override val occurrence: Int = 0,
        val value: Int,
    ) : SavedFilter

    @Serializable
    @SerialName("text")
    data class Text(
        override val path: List<String>,
        override val occurrence: Int = 0,
        val value: String,
    ) : SavedFilter

    /**
     * [value] is the label of the selected option and [index] its position, which tells apart options sharing a
     * label.
     */
    @Serializable
    @SerialName("select")
    data class Select(
        override val path: List<String>,
        override val occurrence: Int = 0,
        val value: String,
        val index: Int,
    ) : SavedFilter

    /**
     * [value] is null when no sort is selected.
     */
    @Serializable
    @SerialName("sort")
    data class Sort(
        override val path: List<String>,
        override val occurrence: Int = 0,
        val value: Selection?,
    ) : SavedFilter {
        @Serializable
        data class Selection(val label: String, val index: Int, val ascending: Boolean)
    }
}
