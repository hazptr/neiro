package neiro.look

import androidx.compose.animation.core.LinearEasing
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import neiro.look.cut.CutStyle
import neiro.look.line.LineStyle

/** How the app is drawn. In [MATERIAL] every hook leaves the part to Mihon's own code. */
enum class Look(internal val style: LookStyle) {
    LINE(LineStyle),
    CUT(CutStyle),
    MATERIAL(NoStyle),
    ;

    /** Its [LoadingMark], for one place. */
    fun loading(): LoadingMark = style.loading()

    /** How it moves, for what isn't drawn in a [LookTheme]. */
    val motion: LookMotion get() = style.motion

    /** What it draws with in a [LookTheme] with these parameters. */
    fun colorsOver(theme: ColorScheme, defaultTheme: Boolean, dark: Boolean, black: Boolean): LookColors =
        style.colorsOver(theme, defaultTheme, dark, black)

    /** What [mark] is drawn with outside a [LookTheme], whose parameters these are. */
    fun loadingColors(
        mark: LoadingMark,
        theme: ColorScheme,
        defaultTheme: Boolean,
        dark: Boolean,
        black: Boolean,
    ): LoadingColors {
        val colors = colorsOver(theme, defaultTheme, dark, black)
        return mark.colors(colors, style.scheme(theme, colors))
    }

    val next: Look get() = entries[(ordinal + 1) % entries.size]
}

/** The look the screens are drawn in. */
val LocalLook = staticCompositionLocalOf { Look.MATERIAL }

/** What the looks draw with; each also works with every theme's colours. */
@Immutable
data class LookColors(
    val bg: Color,
    val ink: Color,
    /** Less important text. */
    val mid: Color,
    /** Sheets and menus. */
    val panel: Color,
    /** What is on or new. */
    val accent: Color,
    val onAccent: Color,
) {
    /** The text of what is read. */
    val done: Color = lerp(bg, ink, 0.42f)

    /** Thin lines. Too faint to carry a meaning alone: thickness, fill or a word does. */
    val rule: Color = lerp(bg, ink, 0.38f)

    companion object {
        fun of(scheme: ColorScheme) = LookColors(
            bg = scheme.background,
            ink = scheme.onBackground,
            mid = scheme.onSurfaceVariant,
            panel = scheme.surfaceContainerHigh,
            accent = scheme.primary,
            onAccent = scheme.onPrimary,
        )
    }
}

internal val LocalLookColors = staticCompositionLocalOf<LookColors?> { null }

/** The look's colours here. */
val lookColors: LookColors
    @Composable get() = LocalLookColors.current ?: LookColors.of(MaterialTheme.colorScheme)

/** The look's colours for what stands on a darkened picture, while [isOnPicture]. */
@Composable
fun PictureColors(isOnPicture: Boolean, content: @Composable () -> Unit) {
    val colors = lookColors
    CompositionLocalProvider(
        LocalLookColors provides if (isOnPicture) colors.copy(bg = Color.Black, ink = Color.White) else colors,
        content = content,
    )
}

/** One look's theme and parts. */
abstract class LookStyle {

    /** The shared parts; those left out are drawn as without a look. */
    abstract val parts: LookParts

    /** Its colours in place of the default theme's, [black] for the pure black dark mode; null keeps the theme's. */
    open fun colors(dark: Boolean, black: Boolean): LookColors? = null

    /** The scheme Material's own parts use, from the [theme]'s one and the look's [colors]. */
    open fun scheme(theme: ColorScheme, colors: LookColors): ColorScheme = theme

    /** The same type at every call, or all text is laid out again. */
    open fun typography(theme: Typography): Typography = theme

    open fun shapes(theme: Shapes): Shapes = theme

    open fun loading(): LoadingMark = LoadingRing()

    open val motion = LookMotion()

    /** What it draws with over [theme]; [defaultTheme]: that is the app's default theme. */
    fun colorsOver(theme: ColorScheme, defaultTheme: Boolean, dark: Boolean, black: Boolean): LookColors =
        (if (defaultTheme) colors(dark, black && dark) else null) ?: LookColors.of(theme)
}

private object NoStyle : LookStyle() {
    override val parts = NoParts

    override val motion = LookMotion(
        pages = PageMove.OVER,
        sheetMs = 300,
        sheetAwayMs = null,
        pickMs = LookMotion.SWAP_MS,
        pickEasing = LinearEasing,
    )
}

private object NoParts : LookParts()
