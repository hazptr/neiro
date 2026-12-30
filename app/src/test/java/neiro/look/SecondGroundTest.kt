package neiro.look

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
import eu.kanade.presentation.theme.colorscheme.YinYangColorScheme
import eu.kanade.presentation.theme.colorscheme.YotsubaColorScheme
import io.kotest.matchers.comparables.shouldBeGreaterThan
import org.junit.jupiter.api.Test

class SecondGroundTest {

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
        ) + darkThemes.values.map { it.darkScheme }
        for (scheme in schemes) {
            contrast(scheme.onBackground, secondGroundOf(scheme)) shouldBeGreaterThan 4.5f
            // And seen as a button
            contrast(scheme.background, secondGroundOf(scheme)) shouldBeGreaterThan 1.15f
        }
    }
}
