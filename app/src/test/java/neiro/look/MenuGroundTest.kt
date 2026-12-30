package neiro.look

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import io.kotest.assertions.withClue
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import neiro.ui.chosenColors
import org.junit.jupiter.api.Test

class MenuGroundTest {

    /** Material's own ground of a menu. */
    private fun ground(look: Look, scheme: ColorScheme, isOverSheet: Boolean): Color =
        menuGround(look, scheme, scheme.surfaceContainerLow, isOverSheet)

    /** A group on a sheet, which a menu over the sheet covers. */
    private fun group(scheme: ColorScheme): Color =
        scheme.onSurface.copy(alpha = 0.07f).compositeOver(scheme.surfaceContainerHigh)

    @Test
    fun `on a light page it is the standard, its shadow shows it`() {
        val scheme = lightColorScheme()
        for (look in Look.entries) {
            for (isOverSheet in listOf(false, true)) {
                ground(look, scheme, isOverSheet) shouldBe scheme.surfaceContainerLow
            }
        }
    }

    @Test
    fun `over a dark page it is the lightest of the theme's grounds`() {
        for (page in listOf(darkColorScheme().surface, Color.Black)) {
            val scheme = darkColorScheme(surface = page)
            for (look in Look.entries) {
                withClue(look) { ground(look, scheme, isOverSheet = false) shouldBe scheme.surfaceContainerHighest }
            }
        }
    }

    @Test
    fun `over a sheet it is a step lighter in Cut, and not in Line, which has no groups there`() {
        val scheme = darkColorScheme()
        val ground = scheme.surfaceContainerHighest
        ground(Look.LINE, scheme, isOverSheet = true) shouldBe ground
        ground(Look.CUT, scheme, isOverSheet = true).red shouldBeGreaterThan ground.red + 0.03f
    }

    @Test
    fun `over a sheet it is lighter than the sheet's groups in every dark theme of Material`() {
        // Tokyo Night has its own test
        for ((name, theme) in darkThemes - "TokyoNight") {
            val scheme = theme.darkScheme
            withClue(name) {
                val ground = ground(Look.MATERIAL, scheme, isOverSheet = true)
                ground.red shouldBeGreaterThan group(scheme).red
                contrast(ground, group(scheme)) shouldBeGreaterThan 1.19f
                contrast(scheme.onSurface, ground) shouldBeGreaterThan 4.4f
            }
        }
    }

    @Test
    fun `over a sheet on black it is 54, the group under it 36`() {
        for ((name, theme) in darkThemes) {
            val scheme = theme.getColorScheme(isDark = true, isAmoled = true, overrideDarkSurfaceContainers = true)
            withClue(name) {
                group(scheme).toArgb() shouldBe Color(36, 36, 36).toArgb()
                ground(Look.MATERIAL, scheme, isOverSheet = true).toArgb() shouldBe Color(54, 54, 54).toArgb()
            }
        }
    }

    @Test
    fun `its icons can be told in every dark theme of Material`() {
        for ((name, theme) in darkThemes) {
            for (isAmoled in listOf(false, true)) {
                val scheme = theme.getColorScheme(isDark = true, isAmoled, overrideDarkSurfaceContainers = true)
                for (isOverSheet in listOf(false, true)) {
                    withClue("$name, black: $isAmoled, over a sheet: $isOverSheet") {
                        val ground = ground(Look.MATERIAL, scheme, isOverSheet)
                        contrast(scheme.onSurfaceVariant, ground) shouldBeGreaterThan 3f
                    }
                }
            }
        }
    }

    @Test
    fun `Tokyo Night keeps its own, as its icons are too weak for a lighter one`() {
        val scheme = darkThemes.getValue("TokyoNight").darkScheme
        for (isOverSheet in listOf(false, true)) {
            ground(Look.MATERIAL, scheme, isOverSheet) shouldBe scheme.surfaceContainerLow
        }
    }

    @Test
    fun `a menu over a page is never the page's own colour, and its chosen row is told from it`() {
        for ((name, theme) in darkThemes) {
            for (isAmoled in listOf(false, true)) {
                val scheme = theme.getColorScheme(isDark = true, isAmoled, overrideDarkSurfaceContainers = true)
                val (chosen, ink) = chosenColors(Look.MATERIAL, scheme)
                for (isOverSheet in listOf(false, true)) {
                    withClue("$name, black: $isAmoled, over a sheet: $isOverSheet") {
                        val ground = ground(Look.MATERIAL, scheme, isOverSheet)
                        if (!isOverSheet) contrast(ground, scheme.surface) shouldBeGreaterThan 1.01f
                        contrast(chosen, ground) shouldBeGreaterThan 2.5f
                        contrast(ink, chosen) shouldBeGreaterThan 4f
                    }
                }
            }
        }
    }
}
