package neiro.look

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit

/** The [largest] size where that fits, as it nearly always does, before the ones down to [least] are gone through. */
internal data class LargestFirst(
    private val least: TextUnit,
    private val largest: TextUnit,
    private val step: TextUnit,
) : TextAutoSize {
    private val smaller = TextAutoSize.StepBased(least, largest, step)

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val whole = performLayout(constraints, text, largest)
        val isCut = whole.hasVisualOverflow || whole.isLineEllipsized(whole.lineCount - 1)
        return if (isCut) with(smaller) { getFontSize(constraints, text) } else largest
    }
}
