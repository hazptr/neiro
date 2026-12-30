package neiro.look

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import eu.kanade.presentation.theme.colorscheme.BaseColorScheme
import eu.kanade.presentation.theme.colorscheme.CatppuccinColorScheme
import eu.kanade.presentation.theme.colorscheme.GreenAppleColorScheme
import eu.kanade.presentation.theme.colorscheme.LavenderColorScheme
import eu.kanade.presentation.theme.colorscheme.MidnightDuskColorScheme
import eu.kanade.presentation.theme.colorscheme.MonochromeColorScheme
import eu.kanade.presentation.theme.colorscheme.NordColorScheme
import eu.kanade.presentation.theme.colorscheme.StrawberryColorScheme
import eu.kanade.presentation.theme.colorscheme.TachiyomiColorScheme
import eu.kanade.presentation.theme.colorscheme.TakoColorScheme
import eu.kanade.presentation.theme.colorscheme.TealTurqoiseColorScheme
import eu.kanade.presentation.theme.colorscheme.TidalWaveColorScheme
import eu.kanade.presentation.theme.colorscheme.TokyoNightColorScheme
import eu.kanade.presentation.theme.colorscheme.YinYangColorScheme
import eu.kanade.presentation.theme.colorscheme.YotsubaColorScheme

/** Every theme but the wallpaper's, by its name. */
internal val darkThemes: Map<String, BaseColorScheme> = listOf<BaseColorScheme>(
    CatppuccinColorScheme,
    GreenAppleColorScheme,
    LavenderColorScheme,
    MidnightDuskColorScheme,
    MonochromeColorScheme,
    NordColorScheme,
    StrawberryColorScheme,
    TachiyomiColorScheme,
    TakoColorScheme,
    TealTurqoiseColorScheme,
    TidalWaveColorScheme,
    TokyoNightColorScheme,
    YinYangColorScheme,
    YotsubaColorScheme,
).associateBy { it.javaClass.simpleName.removeSuffix("ColorScheme") }

internal fun contrast(one: Color, other: Color): Float {
    val (dark, light) = listOf(one.luminance(), other.luminance()).sorted()
    return (light + 0.05f) / (dark + 0.05f)
}
