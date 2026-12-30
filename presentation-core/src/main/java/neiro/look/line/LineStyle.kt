package neiro.look.line

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import neiro.look.LoadingMark
import neiro.look.LookColors
import neiro.look.LookParts
import neiro.look.LookStyle
import tachiyomi.presentation.core.R

/** One ink line runs through every screen, and it swells where you are. */
internal object LineStyle : LookStyle() {
    override val parts: LookParts = LineParts

    override fun loading(): LoadingMark = LineLoadingMark()

    override fun colors(dark: Boolean, black: Boolean): LookColors = when {
        black -> LookColors(
            bg = Color.Black,
            ink = Color(0xFFE9F0EE),
            mid = Color(0xFF97A8A4),
            panel = Color(0xFF0E1312),
            accent = Color(0xFF5FD3C0),
            onAccent = Color(0xFF00201B),
        )

        dark -> LookColors(
            bg = Color(0xFF101615),
            ink = Color(0xFFE9F0EE),
            mid = Color(0xFF9DAFAB),
            panel = Color(0xFF1A2321),
            accent = Color(0xFF5FD3C0),
            onAccent = Color(0xFF00201B),
        )

        else -> LookColors(
            bg = Color(0xFFF5F8F7),
            ink = Color(0xFF14211F),
            mid = Color(0xFF4E605C),
            panel = Color.White,
            accent = Color(0xFF00796B),
            onAccent = Color.White,
        )
    }

    /** Surfaces are the page or a panel, without tints; ink says where you are, the accent what is on. */
    override fun scheme(theme: ColorScheme, colors: LookColors): ColorScheme = with(colors) {
        theme.copy(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = lerp(bg, accent, 0.24f),
            onPrimaryContainer = ink,
            secondary = ink,
            onSecondary = bg,
            secondaryContainer = lerp(panel, ink, 0.2f),
            onSecondaryContainer = ink,
            tertiary = accent,
            onTertiary = onAccent,
            tertiaryContainer = lerp(bg, accent, 0.24f),
            onTertiaryContainer = ink,
            background = bg,
            onBackground = ink,
            surface = bg,
            onSurface = ink,
            surfaceVariant = lerp(panel, ink, 0.08f),
            onSurfaceVariant = mid,
            surfaceTint = bg,
            inverseSurface = ink,
            inverseOnSurface = bg,
            inversePrimary = lerp(accent, bg, 0.35f),
            outline = rule,
            outlineVariant = lerp(bg, ink, 0.18f),
            surfaceBright = bg,
            surfaceDim = bg,
            surfaceContainerLowest = bg,
            surfaceContainerLow = panel,
            surfaceContainer = panel,
            surfaceContainerHigh = panel,
            surfaceContainerHighest = lerp(panel, ink, 0.08f),
        )
    }

    private val type = Typography(
        displayLarge = title(34, 38),
        displayMedium = title(34, 38),
        displaySmall = title(30, 33),
        headlineLarge = title(34, 38),
        headlineMedium = title(34, 38),
        headlineSmall = title(30, 33),
        titleLarge = title(22, 26),
        titleMedium = plain(16, 21, 600),
        titleSmall = plain(15, 20, 600),
        bodyLarge = plain(16, 21, 500),
        bodyMedium = plain(15, 22, 400),
        bodySmall = plain(13, 17, 400),
        labelLarge = plain(14, 18, 650),
        labelMedium = plain(13, 17, 600),
        labelSmall = plain(13, 17, 600),
    )

    override fun typography(theme: Typography): Typography = type

    override fun shapes(theme: Shapes): Shapes = theme.copy(
        extraSmall = RoundedCornerShape(16.dp),
        small = RoundedCornerShape(16.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )
}

@OptIn(ExperimentalTextApi::class)
private fun font(weight: Int, flared: Boolean = false, italic: Boolean = false) = Font(
    resId = R.font.commissioner,
    weight = FontWeight(weight),
    style = if (italic) FontStyle.Italic else FontStyle.Normal,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight),
        FontVariation.Setting("FLAR", if (flared) 100f else 0f),
        FontVariation.Setting("VOLM", if (flared) 100f else 0f),
        FontVariation.Setting("slnt", if (italic) -12f else 0f),
    ),
)

/** Stroke ends that thicken like the line, for titles. */
private val Flared = FontFamily(font(700, flared = true))

private val Plain = FontFamily(
    listOf(400, 450, 500, 600, 650, 700).map { font(it) } + listOf(400, 600, 700).map { font(it, italic = true) },
)

private fun title(size: Int, line: Int) = TextStyle(
    fontFamily = Flared,
    fontWeight = FontWeight.Bold,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = (-0.01).em,
)

private fun plain(size: Int, line: Int, weight: Int) = TextStyle(
    fontFamily = Plain,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    fontFeatureSettings = "tnum",
)

/** The sizes Line's own parts add to the theme's. */
object LineType {
    /** Headings inside a list, a step under the page's own. */
    val group: TextStyle = title(18, 22)
    val button: TextStyle = plain(18, 22, 650)
}
