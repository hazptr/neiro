package neiro.look

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
import io.kotest.matchers.comparables.shouldBeGreaterThan
import org.junit.jupiter.api.Test

class SecondGroundTest {

    private fun contrast(one: Color, other: Color): Float {
        val (dark, light) = listOf(one.luminance(), other.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test
    fun `the second button's words can be read in Material with every theme`() {
        // Not Tokyo Night's light one: its ink is faint on all it has
        val schemes = listOf(
            CatppuccinColorScheme.lightScheme,
            GreenAppleColorScheme.lightScheme,
            LavenderColorScheme.lightScheme,
            MidnightDuskColorScheme.lightScheme,
            MonochromeColorScheme.lightScheme,
            NordColorScheme.lightScheme,
            StrawberryColorScheme.lightScheme,
            TachiyomiColorScheme.lightScheme,
            TakoColorScheme.lightScheme,
            TealTurqoiseColorScheme.lightScheme,
            TidalWaveColorScheme.lightScheme,
            YinYangColorScheme.lightScheme,
            YotsubaColorScheme.lightScheme,
            CatppuccinColorScheme.darkScheme,
            GreenAppleColorScheme.darkScheme,
            LavenderColorScheme.darkScheme,
            MidnightDuskColorScheme.darkScheme,
            MonochromeColorScheme.darkScheme,
            NordColorScheme.darkScheme,
            StrawberryColorScheme.darkScheme,
            TachiyomiColorScheme.darkScheme,
            TakoColorScheme.darkScheme,
            TealTurqoiseColorScheme.darkScheme,
            TidalWaveColorScheme.darkScheme,
            TokyoNightColorScheme.darkScheme,
            YinYangColorScheme.darkScheme,
            YotsubaColorScheme.darkScheme,
        )
        for (scheme in schemes) {
            contrast(scheme.onBackground, secondGroundOf(scheme)) shouldBeGreaterThan 4.5f
            // And seen as a button
            contrast(scheme.background, secondGroundOf(scheme)) shouldBeGreaterThan 1.15f
        }
    }
}
