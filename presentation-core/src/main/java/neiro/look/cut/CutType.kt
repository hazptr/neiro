package neiro.look.cut

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import tachiyomi.presentation.core.R
import java.util.Locale

/** Cut's text: a condensed italic for titles and numbers, which leans with the panels, and an upright for the rest. */
object CutType {
    val Heavy = FontWeight(850)

    /** Labels, and the title of a row. */
    val Strong = FontWeight(650)
    val Body = FontWeight(500)
    val Quiet = FontWeight(420)

    // The fonts have next to no Vietnamese, and a word half in another font is worse than the system's
    // Asked for each time: the app's language changes while it runs
    private val hasLanguage get() = Locale.getDefault().language != "vi"

    private val leaning = family(R.font.neiro_sofia_sans_condensed_italic, FontStyle.Italic, Body, Heavy)
    private val upright = family(R.font.neiro_sofia_sans_semi_condensed, FontStyle.Normal, Quiet, Body, Strong, Heavy)

    /** A screen's title. */
    val screen get() = title(40, 42)

    /** A series' title on its own page. */
    val series get() = title(38, 40)

    /** A heading in a page, a sheet's or dialog's title, the main button. */
    val heading get() = title(24, 28)

    /** A chapter's number in the list. */
    val number get() = title(28, 30).copy(fontFeatureSettings = "tnum")

    /** The title of a row. */
    val row get() = text(17, 22, Strong)
    val rowSmall get() = text(15, 20, Strong)
    val body get() = text(16, 22, Quiet)
    val small get() = text(14, 18, Quiet)
    val label get() = text(14, 18, Strong)
    internal val labelSmall = 13.sp

    private fun title(size: Int, line: Int) = TextStyle(
        fontFamily = if (hasLanguage) leaning else FontFamily.Default,
        fontStyle = FontStyle.Italic,
        fontWeight = Heavy,
        fontSize = size.sp,
        lineHeight = line.sp,
    )

    private fun text(size: Int, line: Int, weight: FontWeight) = TextStyle(
        fontFamily = if (hasLanguage) upright else FontFamily.Default,
        // Said out loud: a menu inside an italic title would take its slant
        fontStyle = FontStyle.Normal,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = line.sp,
    )

    private fun family(font: Int, style: FontStyle, vararg weights: FontWeight) = FontFamily(
        weights.map {
            Font(font, it, style, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
        },
    )
}

/** This style for [text]: all of it in the system's font when Cut's lacks some of its letters. */
@Composable
fun TextStyle.fitted(text: String): TextStyle = remember(this, text) {
    when {
        // Scripts with no slant of their own: a forced one leans against Arabic, and breaks up Chinese characters
        text.any { it.isLetter() && (it in '\u0590'..'\u1DFF' || it >= '\u2E80') } ->
            copy(fontFamily = FontFamily.Default, fontStyle = FontStyle.Normal, fontSize = fontSize * 0.8f)

        // The system's letters are wider and taller at the same size
        text.any { it in '\u1E00'..'\u1EFF' || it in OTHER_VIETNAMESE } ->
            copy(fontFamily = FontFamily.Default, fontSize = fontSize * 0.8f)

        else -> this
    }
}

/** This style at [size], its lines as close as before. */
fun TextStyle.sized(size: TextUnit): TextStyle = copy(fontSize = size, lineHeight = lineHeight * (size / fontSize))

private const val OTHER_VIETNAMESE = "\u0128\u0129\u0168\u0169\u01A0\u01A1\u01AF\u01B0"

private operator fun TextUnit.div(other: TextUnit): Float = value / other.value
