package neiro.look.cut

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import neiro.look.LoadingMark
import neiro.look.LookColors
import neiro.look.LookMotion
import neiro.look.LookParts
import neiro.look.LookStyle

/** Every screen laid out like a manga page: panels, and gutters that lean. */
internal object CutStyle : LookStyle() {
    override val parts: LookParts = CutParts

    override fun loading(): LoadingMark = CutLoadingMark()

    override val motion =
        LookMotion(
            slideMs = LookMotion.CUT_MS,
            sheetMs = 240,
            sheetAwayMs = 180,
            unfoldMs = 200,
            pickMs = LookMotion.CUT_MS,
        )

    override fun colors(dark: Boolean, black: Boolean): LookColors = when {
        black -> Black
        dark -> Dark
        else -> Light
    }

    /** The page's one colour everywhere, [LookColors.panel] for what lies on it; what is picked is in ink. */
    override fun scheme(theme: ColorScheme, colors: LookColors): ColorScheme {
        val soft = colors.tone.compositeOver(colors.bg)
        return theme.copy(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            primaryContainer = lerp(colors.bg, colors.accent, 0.24f),
            onPrimaryContainer = colors.ink,
            inversePrimary = when (colors) {
                Light -> Dark.accent
                Dark, Black -> Light.accent
                else -> theme.inversePrimary
            },
            secondary = colors.ink,
            onSecondary = colors.bg,
            secondaryContainer = colors.ink,
            onSecondaryContainer = colors.bg,
            tertiary = colors.mid,
            onTertiary = colors.bg,
            tertiaryContainer = soft,
            onTertiaryContainer = colors.ink,
            background = colors.bg,
            onBackground = colors.ink,
            surface = colors.bg,
            onSurface = colors.ink,
            surfaceVariant = colors.panel,
            onSurfaceVariant = colors.mid,
            // Nothing is tinted for being higher up
            surfaceTint = colors.bg,
            inverseSurface = colors.ink,
            inverseOnSurface = colors.bg,
            outline = colors.rule,
            outlineVariant = lerp(colors.bg, colors.ink, 0.18f),
            surfaceBright = colors.bg,
            surfaceDim = colors.panel,
            surfaceContainerLowest = colors.bg,
            surfaceContainerLow = colors.panel,
            surfaceContainer = colors.panel,
            surfaceContainerHigh = colors.panel,
            surfaceContainerHighest = lerp(colors.panel, colors.ink, 0.08f),
        )
    }

    override fun typography(theme: Typography): Typography = cutTypography()

    override fun shapes(theme: Shapes): Shapes = Corners
}

private val Light = LookColors(
    bg = Color(0xFFFFFFFF),
    ink = Color(0xFF15181A),
    mid = Color(0xFF565E62),
    panel = Color(0xFFE6E9EA),
    accent = Color(0xFFC22F1D),
    onAccent = Color(0xFFFFFFFF),
)

private val Dark = LookColors(
    bg = Color(0xFF131517),
    ink = Color(0xFFF0F2F2),
    mid = Color(0xFFA2AAAE),
    panel = Color(0xFF24282B),
    accent = Color(0xFFFF7A5C),
    onAccent = Color(0xFF2B0700),
)

private val Black = Dark.copy(bg = Color(0xFF000000), mid = Color(0xFF9AA2A6), panel = Color(0xFF141719))

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val Corners = RoundedCornerShape(2.dp).let {
    Shapes(
        extraSmall = it,
        small = it,
        medium = it,
        large = it,
        extraLarge = it,
        largeIncreased = it,
        extraLargeIncreased = it,
        extraExtraLarge = it,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun cutTypography() = with(CutType) {
    Typography(
        displayLarge = screen,
        displayMedium = screen,
        displaySmall = series,
        headlineLarge = screen,
        headlineMedium = series,
        // Material's own dialogs and sheets put their titles in it: a series' or screen's size would fill them
        headlineSmall = heading,
        titleLarge = heading,
        titleMedium = row,
        titleSmall = rowSmall,
        bodyLarge = row.copy(fontWeight = Body),
        bodyMedium = body,
        bodySmall = small,
        labelLarge = rowSmall,
        labelMedium = label,
        labelSmall = label.copy(fontSize = labelSmall),
        displayLargeEmphasized = screen,
        displayMediumEmphasized = screen,
        displaySmallEmphasized = series,
        headlineLargeEmphasized = screen,
        headlineMediumEmphasized = series,
        headlineSmallEmphasized = heading,
        titleLargeEmphasized = heading,
        titleMediumEmphasized = row,
        titleSmallEmphasized = rowSmall,
        bodyLargeEmphasized = row,
        bodyMediumEmphasized = body.copy(fontWeight = Strong),
        bodySmallEmphasized = small.copy(fontWeight = Strong),
        labelLargeEmphasized = rowSmall,
        labelMediumEmphasized = label,
        labelSmallEmphasized = label.copy(fontSize = labelSmall),
    )
}
